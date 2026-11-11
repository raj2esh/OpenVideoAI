package app.openvideoai

import app.openvideoai.data.api.*
import app.openvideoai.data.store.ProjectStore
import app.openvideoai.domain.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApiClientTests {
    private lateinit var server: MockWebServer
    @Before fun up() { server = MockWebServer().also { it.start() } }
    @After fun down() { server.shutdown() }
    private fun client(token: String = "") = OvaiClient(server.url("/").toString(), token)

    @Test fun healthParses() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"status":"ok","version":"0.1.0","api_version":1,"auth_required":true,"mock_mode":false,"uptime_s":3}"""))
        val h = client().health(); assertEquals(1, h.apiVersion); assertTrue(h.authRequired); assertEquals("/v1/health", server.takeRequest().path)
    }
    @Test fun bearerTokenSentOnlyWhenConfigured() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"models":[]}""")); server.enqueue(MockResponse().setBody("""{"models":[]}"""))
        client("s3cret").models(); assertEquals("Bearer s3cret", server.takeRequest().getHeader("Authorization"))
        client().models(); assertNull(server.takeRequest().getHeader("Authorization"))
    }
    @Test fun unauthorizedGivesFriendlyError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail":"invalid or missing bearer token"}"""))
        try { client("bad").capabilities(); fail() } catch (e: ApiException) { assertEquals(401, e.code); assertTrue("access token" in e.message!!); assertFalse("bad" in e.message!!) }
    }
    @Test fun validationErrorSurfacesServerDetail() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"detail":"num_frames must be 4k+1"}"""))
        try { client().submit(SubmitJob("t2v", "m", "p", null, buildJsonObject { put("prompt", "x") })); fail() } catch (e: ApiException) { assertEquals(422, e.code); assertEquals("num_frames must be 4k+1", e.message) }
    }
    @Test fun submitSendsSnakeCaseBodyAndParsesJob() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"j1","project_id":"p","scene_id":"s1","model_id":"m","task":"t2v","status":"waiting","progress":null,"queue_position":2,"message":"queued","created":1.0,"outputs":[]}"""))
        val j = client().submit(SubmitJob("t2v", "m", "p", "s1", buildJsonObject { put("prompt", "x") }))
        assertEquals(2, j.queuePosition); assertEquals(JobStatus.WAITING, j.state)
        val body = server.takeRequest().body.readUtf8(); assertTrue("\"model_id\":\"m\"" in body && "\"project_id\":\"p\"" in body && "\"scene_id\":\"s1\"" in body)
    }
    @Test fun cancelAndRetryUsePost() = runBlocking {
        val job = """{"id":"j1","task":"t","status":"cancelled","outputs":[]}"""
        server.enqueue(MockResponse().setBody(job)); server.enqueue(MockResponse().setResponseCode(201).setBody(job))
        client().cancel("j1"); client().retry("j1")
        assertEquals("POST /v1/jobs/j1/cancel", server.takeRequest().let { "${it.method} ${it.path}" }); assertEquals("POST /v1/jobs/j1/retry", server.takeRequest().let { "${it.method} ${it.path}" })
    }
    @get:Rule val tmp = TemporaryFolder()
    @Test fun downloadWritesAtomically() = runBlocking {
        server.enqueue(MockResponse().setBody("hello-bytes")); val dest = tmp.newFolder().resolve("sub/out.bin")
        client().download("j1", "clip_seed1.mp4", dest); assertEquals("hello-bytes", dest.readText()); assertFalse(java.io.File(dest.path + ".part").exists())
        assertEquals("/v1/jobs/j1/files/clip_seed1.mp4", server.takeRequest().path)
    }
    @Test fun failedDownloadLeavesNoFile() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail":"no such output"}""")); val dest = tmp.newFolder().resolve("out.bin")
        try { client().download("j1", "x", dest); fail() } catch (e: ApiException) { assertEquals(404, e.code) }
        assertFalse(dest.exists()); assertFalse(java.io.File(dest.path + ".part").exists())
    }
    @Test fun uploadIsMultipart() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"upload_id":"u1","kind":"image","bytes":3}""")); val f = tmp.newFile("a.png").also { it.writeText("abc") }
        assertEquals("u1", client().upload(f, "image/png").uploadId); val r = server.takeRequest(); assertTrue(r.getHeader("Content-Type")!!.startsWith("multipart/form-data")); assertTrue("filename=\"a.png\"" in r.body.readUtf8())
    }
    @Test fun capabilitiesParseGpuAndExport() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"api_version":1,"gpus":[{"index":0,"name":"A6000","vram_total_mb":49140,"vram_used_mb":6,"vram_free_mb":49000}],"ram":{"total_mb":1,"available_mb":1},"disk":{"free_gb":10.5,"total_gb":20},"export":{"heights":[480,720],"fps":[24,30],"aspects":["16:9"],"subtitles":true,"transitions":["cut","fade"],"ffmpeg":{"version":"v","gpl":true}},"tasks":["t2v"],"limits":{"max_upload_mb":200}}"""))
        val c = client().capabilities(); assertEquals("A6000", c.gpus[0].name); assertEquals(listOf(480, 720), c.export.heights); assertTrue(c.export.ffmpeg!!.gpl)
    }
    @Test fun eventsEmitJobUpdatesAndIgnoreGarbage() = runBlocking {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : okhttp3.WebSocketListener() {
            override fun onOpen(ws: okhttp3.WebSocket, r: okhttp3.Response) { ws.send("""{"type":"hello"}"""); ws.send("not json"); ws.send("""{"type":"job","job":{"id":"j9","task":"t2v","status":"running","progress":0.5,"message":"step 5/10"}}"""); ws.close(1000, "bye") }
        }))
        val evs = client("tok").events().take(2).toList()
        assertTrue(evs[0] is WsEvent.Connected); assertEquals(0.5, (evs[1] as WsEvent.JobUpdate).job.progress!!, 0.0)
        assertEquals("Bearer tok", server.takeRequest().getHeader("Authorization"))
    }
}

class UrlPolicyTests {
    private fun ok(s: String) = ServerUrlPolicy.check(s) as ServerUrlPolicy.Result.Ok
    @Test fun lanHttpAllowed() { assertEquals("http://192.168.1.20:8765", ok("192.168.1.20:8765").normalized); assertTrue(ok("http://10.8.1.106:8765/").isLocal); assertTrue(ok("http://172.20.0.5").isLocal); assertTrue(ok("gpu-box.local:8765").isLocal); assertTrue(ok("localhost:8765").isLocal) }
    @Test fun remoteNeedsHttps() {
        assertTrue(ServerUrlPolicy.check("http://example.com") is ServerUrlPolicy.Result.Rejected); assertTrue(ServerUrlPolicy.check("8.8.8.8:80") is ServerUrlPolicy.Result.Rejected)
        assertTrue(ServerUrlPolicy.check("http://172.32.0.1") is ServerUrlPolicy.Result.Rejected); assertFalse(ok("https://my.server.example").isLocal)
    }
    @Test fun badInputsRejected() { for (s in listOf("", "  ", "ftp://x", "http://user:pw@192.168.1.2", "http://")) assertTrue(s, ServerUrlPolicy.check(s) is ServerUrlPolicy.Result.Rejected) }
}

class ProjectStoreTests {
    @get:Rule val tmp = TemporaryFolder()
    private fun store() = ProjectStore(tmp.root.resolve("projects"))
    @Test fun createSaveLoadListDelete() {
        val s = store(); val p = s.create("My film", now = 5); assertEquals(p.id, s.list().single().id)
        s.save(p.copy(brief = Brief(idea = "boats"), scenes = listOf(Scene("s1", title = "Dock"))))
        assertEquals("boats", store().load(p.id)!!.brief.idea)                     // survives a "restart" (new store instance)
        assertTrue(s.delete(p.id)); assertTrue(s.list().isEmpty()); assertNull(s.load(p.id))
    }
    @Test fun atomicSaveLeavesNoTempFile() { val s = store(); val p = s.create("x"); s.save(p); assertFalse(s.dir(p.id).resolve("project.json.tmp").exists()) }
    @Test fun corruptProjectIsSkippedNotCrashing() { val s = store(); val p = s.create("x"); s.dir(p.id).resolve("project.json").writeText("{ not json"); assertTrue(s.list().isEmpty()); s.create("y"); assertEquals(1, s.list().size) }
    @Test fun importAssetSanitizesNamesAndAvoidsOverwrite() {
        val s = store(); val p = s.create("x")
        val a = s.importAsset(p.id, "one".byteInputStream(), "../../evil name!.png"); val b = s.importAsset(p.id, "two".byteInputStream(), "../../evil name!.png")
        assertTrue(a.startsWith("assets/") && ".." !in a && " " !in a); assertNotEquals(a, b)
        assertEquals("one", s.resolve(p.id, a).readText()); assertEquals("two", s.resolve(p.id, b).readText())
    }
    @Test fun pathTraversalRejected() {
        val s = store(); val p = s.create("x")
        assertThrows(IllegalArgumentException::class.java) { s.resolve(p.id, "../../etc/passwd") }; assertThrows(IllegalArgumentException::class.java) { s.dir("../x") }
        val other = s.create("y"); assertThrows(IllegalArgumentException::class.java) { s.resolve(p.id, "../${other.id}/project.json") }
    }
    @Test fun deleteRemovesAllFilesAndUsedBytes() {
        val s = store(); val p = s.create("x"); s.importAsset(p.id, ByteArray(1000).inputStream(), "a.bin"); assertTrue(s.usedBytes(p.id) >= 1000)
        s.delete(p.id); assertFalse(s.dir(p.id).exists())
    }
    @Test fun listSortedByRecentFirst() {
        val s = store(); val a = s.create("a"); Thread.sleep(5); val b = s.create("b"); Thread.sleep(5); s.save(a)
        assertEquals(listOf(a.id, b.id), s.list().map { it.id })
    }
}
