package app.openvideoai.data.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : IOException(message)

/** Thin typed client for the documented OpenVideo AI server API (docs/API.md). The token is only ever sent as a Bearer header. */
class OvaiClient(baseUrl: String, private val token: String = "", http: OkHttpClient = defaultHttp()) {
    private val base = baseUrl.trimEnd('/')
    private val http = http
    private val json = ApiJson

    private fun req(path: String) = Request.Builder().url("$base$path").apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }

    private fun <T> exec(rb: Request.Builder, parse: (String) -> T): T {
        http.newCall(rb.build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw ApiException(r.code, errorMessage(r.code, body))
            return parse(body)
        }
    }

    private fun errorMessage(code: Int, body: String): String {
        val detail = runCatching { json.parseToJsonElement(body).let { (it as? JsonObject)?.get("detail")?.toString()?.trim('"') } }.getOrNull()
        return when (code) {
            401 -> "Authentication failed: the server requires a valid access token"
            else -> detail ?: "HTTP $code"
        }
    }

    suspend fun health(): Health = withContext(Dispatchers.IO) { exec(req("/v1/health")) { json.decodeFromString(it) } }
    suspend fun capabilities(): Capabilities = withContext(Dispatchers.IO) { exec(req("/v1/capabilities")) { json.decodeFromString(it) } }
    suspend fun models(): List<ModelInfo> = withContext(Dispatchers.IO) { exec(req("/v1/models")) { json.decodeFromString<ModelList>(it).models } }
    suspend fun voices(): VoiceList = withContext(Dispatchers.IO) { exec(req("/v1/voices")) { json.decodeFromString(it) } }
    suspend fun unload(modelId: String) = withContext(Dispatchers.IO) { exec(req("/v1/models/$modelId/unload").post("".toRequestBody())) { } }

    suspend fun submit(job: SubmitJob): Job = withContext(Dispatchers.IO) {
        exec(req("/v1/jobs").post(json.encodeToString(job).toRequestBody("application/json".toMediaType()))) { json.decodeFromString(it) }
    }
    suspend fun jobs(projectId: String? = null): JobList = withContext(Dispatchers.IO) {
        exec(req("/v1/jobs" + (projectId?.let { "?project_id=$it" } ?: ""))) { json.decodeFromString(it) }
    }
    suspend fun job(id: String): Job = withContext(Dispatchers.IO) { exec(req("/v1/jobs/$id")) { json.decodeFromString(it) } }
    suspend fun cancel(id: String): Job = withContext(Dispatchers.IO) { exec(req("/v1/jobs/$id/cancel").post("".toRequestBody())) { json.decodeFromString(it) } }
    suspend fun retry(id: String): Job = withContext(Dispatchers.IO) { exec(req("/v1/jobs/$id/retry").post("".toRequestBody())) { json.decodeFromString(it) } }
    suspend fun deleteJob(id: String) = withContext(Dispatchers.IO) { exec(req("/v1/jobs/$id").delete()) { } }

    suspend fun upload(file: File, mime: String = "application/octet-stream"): UploadResult = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("file", file.name, file.asRequestBody(mime.toMediaType())).build()
        exec(req("/v1/uploads").post(body)) { json.decodeFromString(it) }
    }

    /** Streams a job output to [dest] (written to a .part file first, so a failed transfer never leaves a truncated file). */
    suspend fun download(jobId: String, name: String, dest: File, onProgress: (Long, Long) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val part = File(dest.path + ".part")
        http.newCall(req("/v1/jobs/$jobId/files/${java.net.URLEncoder.encode(name, "UTF-8")}").build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException(r.code, errorMessage(r.code, r.body?.string().orEmpty()))
            val total = r.body!!.contentLength(); var done = 0L
            r.body!!.byteStream().use { ins -> part.outputStream().use { out -> val buf = ByteArray(64 * 1024); while (true) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n); done += n; onProgress(done, total) } } }
        }
        if (!part.renameTo(dest)) { part.delete(); throw IOException("could not save ${dest.name}") }
    }

    /** Live job events. Emits [WsEvent.Connected]/[WsEvent.Disconnected] so callers can resync after a reconnect. */
    fun events(): Flow<WsEvent> = callbackFlow {
        val wsUrl = base.replaceFirst("http", "ws") + "/v1/ws"
        val request = Request.Builder().url(wsUrl).apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }.build()
        val ws = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { trySend(WsEvent.Connected) }
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { json.decodeFromString<JobEvent>(text) }.getOrNull()?.let { if (it.type == "job" && it.job != null) trySend(WsEvent.JobUpdate(it.job)) }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { trySend(WsEvent.Disconnected(reason.ifEmpty { "closed ($code)" })); close() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                trySend(WsEvent.Disconnected(if (response?.code == 401) "authentication failed" else t.message ?: "connection lost")); close()
            }
        })
        awaitClose { ws.cancel() }
    }

    companion object {
        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS).build()
    }
}

sealed class WsEvent {
    data object Connected : WsEvent()
    data class Disconnected(val reason: String) : WsEvent()
    data class JobUpdate(val job: Job) : WsEvent()
}
