package app.openvideoai

import app.openvideoai.data.api.*
import app.openvideoai.domain.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

private fun clip(id: String, dur: Long = 4000, speed: Float = 1f, tr: String = "cut") = TlClip(id, "assets/$id.mp4", id, dur, speed = speed, transition = tr)

class TimelineTests {
    @Test fun durationAccountsForSpeedAndTrim() {
        val c = clip("a", 10_000).copy(trimStartMs = 2000, trimEndMs = 6000, speed = 2f)
        assertEquals(2000, c.durationMs)
    }
    @Test fun totalWithCutsIsSum() = assertEquals(9000, Timeline(listOf(clip("a", 4000), clip("b", 5000))).totalMs(true))
    @Test fun overlapModelMatchesFfmpegXfade() {
        val t = Timeline(listOf(clip("a", 4000), clip("b", 5000, tr = "fade")))
        assertEquals(8500, t.totalMs(true)); assertEquals(9000, t.totalMs(false))
        assertEquals(3500, t.clipStartMs(1, true)); assertEquals(4000, t.clipStartMs(1, false))
    }
    @Test fun overlapIsClampedToHalfOfShorterClip() {
        val t = Timeline(listOf(clip("a", 4000), clip("b", 600, tr = "fade").copy(transitionMs = 3000)))
        assertEquals(300, t.overlapMs(1))
    }
    @Test fun splitProducesTwoClipsCoveringSameSource() {
        val t = Timeline(listOf(clip("a", 4000)))
        val s = TimelineOps.split(t, "a", 1500, "b")
        assertEquals(2, s.clips.size); assertEquals(1500, s.clips[0].durationMs); assertEquals(2500, s.clips[1].durationMs)
        assertEquals(s.clips[0].trimEndMs, s.clips[1].trimStartMs); assertEquals(t.totalMs, s.totalMs)
    }
    @Test fun splitWithSpeedUsesSourceTime() {
        val s = TimelineOps.split(Timeline(listOf(clip("a", 8000, speed = 2f))), "a", 1000, "b")   // 1s of timeline = 2s of source
        assertEquals(2000, s.clips[0].trimEndMs)
    }
    @Test fun splitNearEdgesIsRejected() {
        val t = Timeline(listOf(clip("a", 4000)))
        assertSame(t, TimelineOps.split(t, "a", 50, "b")); assertSame(t, TimelineOps.split(t, "a", 3950, "b")); assertSame(t, TimelineOps.split(t, "nope", 1000, "b"))
    }
    @Test fun splitInSecondClipUsesItsOwnOffset() {
        val s = TimelineOps.split(Timeline(listOf(clip("a", 4000), clip("b", 4000))), "b", 6000, "c", overlapping = false)
        assertEquals(listOf("a", "b", "c"), s.clips.map { it.id }); assertEquals(2000, s.clips[1].durationMs)
    }
    @Test fun trimClampsToSource() {
        val t = TimelineOps.trim(Timeline(listOf(clip("a", 4000))), "a", -5, 99_999)
        assertEquals(0, t.clips[0].trimStartMs); assertEquals(4000, t.clips[0].trimEndMs)
        val u = TimelineOps.trim(t, "a", 3900, 3950); assertTrue(u.clips[0].durationMs >= TimelineOps.MIN_CLIP_MS)
    }
    @Test fun moveAndDeleteKeepFirstClipTransitionCut() {
        val t = Timeline(listOf(clip("a"), clip("b", tr = "fade"), clip("c", tr = "fade")))
        assertEquals("cut", TimelineOps.move(t, 1, 0).clips[0].transition)
        assertEquals("cut", TimelineOps.delete(t, "a").clips[0].transition)
        assertEquals(listOf("b", "c", "a"), TimelineOps.move(t, 0, 2).clips.map { it.id })
    }
    @Test fun firstClipCannotGetTransition() = assertEquals("cut", TimelineOps.setTransition(Timeline(listOf(clip("a"))), "a", "fade").clips[0].transition)
    @Test fun rotateCycles() { var t = Timeline(listOf(clip("a"))); repeat(4) { t = TimelineOps.rotate(t, "a") }; assertEquals(0, t.clips[0].rotate) }
    @Test fun invalidClipsRejected() {
        assertThrows(IllegalArgumentException::class.java) { clip("a").copy(trimEndMs = 99_999) }
        assertThrows(IllegalArgumentException::class.java) { clip("a").copy(speed = 9f) }
        assertThrows(IllegalArgumentException::class.java) { Crop(0.6f, 0f, 0.6f, 1f) }
    }
    @Test fun clipAtFindsClip() { val t = Timeline(listOf(clip("a", 4000), clip("b", 4000))); assertEquals(0, t.clipAt(3999, false)); assertEquals(1, t.clipAt(4000, false)) }
    @Test fun historyUndoRedo() {
        var h = History(Timeline())
        val t1 = Timeline(listOf(clip("a"))); val t2 = TimelineOps.add(t1, clip("b"))
        h = h.push(t1).push(t2); assertEquals(2, h.current.clips.size)
        h = h.undo(); assertEquals(1, h.current.clips.size); assertTrue(h.canRedo)
        h = h.undo().undo(); assertTrue(h.current.clips.isEmpty()); assertFalse(h.canUndo)
        h = h.redo(); assertEquals(1, h.current.clips.size)
        h = h.push(t2); assertFalse(h.canRedo)                       // new edit clears redo
        assertSame(h, h.push(h.current))                             // no-op edit adds nothing
    }
    @Test fun historyIsBounded() { var h = History(0, limit = 3); for (i in 1..10) h = h.push(i); assertEquals(3, h.undoStack.size); assertEquals(10, h.current) }
    @Test fun reorderHelper() { assertEquals(listOf(2, 1, 3), listOf(1, 2, 3).moved(1, 0)); assertEquals(listOf(1, 2, 3), listOf(1, 2, 3).moved(5, 0)) }
}

class FadeTests {
    @Test fun gainRamps() {
        assertEquals(0f, fadeGain(0.0, 1f, 1000, 0, 10_000), 1e-6f)
        assertEquals(.5f, fadeGain(500.0, 1f, 1000, 0, 10_000), 1e-6f)
        assertEquals(1f, fadeGain(5000.0, 1f, 1000, 1000, 10_000), 1e-6f)
        assertEquals(.25f, fadeGain(9750.0, 1f, 0, 1000, 10_000), 1e-6f)
        assertEquals(.4f, fadeGain(5000.0, .4f, 0, 0, 10_000), 1e-6f)
    }
    @Test fun dipPeaksAtCut() {
        val b = listOf(4000L to 1000L)
        assertEquals(1f, dipAlpha(4000, b), 1e-6f); assertEquals(0f, dipAlpha(3500, b), 1e-6f); assertEquals(.5f, dipAlpha(3750, b), 1e-6f); assertEquals(0f, dipAlpha(0, b), 0f)
    }
}

class ExportTests {
    private val caps = RenderCapabilities(listOf(480, 720, 1080), listOf(24), listOf("16:9", "9:16"), listOf("cut", "fade"), true)
    @Test fun frameSizes() {
        assertEquals(1280 to 720, ExportValidation.frameSize("16:9", 720)); assertEquals(720 to 1280, ExportValidation.frameSize("9:16", 720))
        assertEquals(1080 to 1080, ExportValidation.frameSize("1:1", 1080)); assertEquals(1080 to 1350, ExportValidation.frameSize("4:5", 1080))   // portrait: preset = width, like Reels/Shorts
    }
    @Test fun rejectsUnsupportedOptions() {
        assertTrue(ExportValidation.validate(ExportSettings(height = 720, fps = 24), caps).isEmpty())
        assertTrue(ExportValidation.validate(ExportSettings(height = 2160), caps).any { "2160p" in it })
        assertTrue(ExportValidation.validate(ExportSettings(fps = 60), caps).any { "60 fps" in it })
        assertTrue(ExportValidation.validate(ExportSettings(aspect = "1:1"), caps).any { "aspect" in it })
        assertTrue(ExportValidation.validate(ExportSettings(videoBitrateKbps = 10), caps).isNotEmpty())
        assertTrue(ExportValidation.validate(ExportSettings(audioBitrateKbps = 8), caps).isNotEmpty())
        assertTrue(ExportValidation.validate(ExportSettings(renderer = "SERVER", crf = 3), caps).isNotEmpty())
    }
    @Test fun heightsLimitedByEncoder() {
        assertEquals(listOf(480, 720, 1080), ExportValidation.heightsFor(1920, 1088)); assertEquals(listOf(480, 720), ExportValidation.heightsFor(1280, 720))
        assertEquals(emptyList<Int>(), ExportValidation.heightsFor(320, 240))
    }
    @Test fun sizeEstimate() = assertEquals(60.0 * (4500 + 192) / 8 / 1024, ExportValidation.estimateSizeMb(60_000, 4500, 192), 1e-6)
}

class JobStateTests {
    @Test fun flags() {
        assertTrue(JobStatus.WAITING.canCancel); assertTrue(JobStatus.RUNNING.canCancel); assertFalse(JobStatus.COMPLETED.canCancel)
        assertTrue(JobStatus.FAILED.canRetry); assertTrue(JobStatus.CANCELLED.canRetry); assertFalse(JobStatus.RUNNING.canRetry)
    }
    @Test fun staleEventsIgnored() {
        assertFalse(JobStatus.RUNNING.accepts(JobStatus.PREPARING)); assertFalse(JobStatus.COMPLETED.accepts(JobStatus.RUNNING)); assertFalse(JobStatus.CANCELLED.accepts(JobStatus.RUNNING))
        assertTrue(JobStatus.WAITING.accepts(JobStatus.RUNNING)); assertTrue(JobStatus.RUNNING.accepts(JobStatus.FAILED)); assertTrue(JobStatus.RUNNING.accepts(JobStatus.WAITING))
    }
    @Test fun parse() { assertEquals(JobStatus.RUNNING, JobStatus.parse("running")); assertThrows(IllegalStateException::class.java) { JobStatus.parse("bogus") } }
}

class SerializationTests {
    private val serverStoryboard = """{"title":"Tides","hook":"h","scenes":[{"scene_id":"s1","title":"Moon","description":"d","narration":"n","visual_prompt":"moon over sea","camera_movement":"pan","subject_movement":"","lighting":"dusk","environment":"beach","duration_s":3.5,"transition":"fade","required_assets":["moon"],"extra_field":1}],"call_to_action":null}"""
    @Test fun storyboardFromServerJson() {
        val sb = ApiJson.decodeFromString<Storyboard>(serverStoryboard)
        assertEquals("s1", sb.scenes[0].sceneId); assertEquals(3.5, sb.scenes[0].durationS, 0.0); assertEquals(listOf("moon"), sb.scenes[0].requiredAssets); assertNull(sb.callToAction)
    }
    @Test fun storyboardRoundTrip() { val sb = ApiJson.decodeFromString<Storyboard>(serverStoryboard); assertEquals(sb, ApiJson.decodeFromString<Storyboard>(ApiJson.encodeToString(sb))) }
    @Test fun projectRoundTripKeepsLocalState() {
        val p = Project("abc123", "P", 1, 2, scenes = listOf(Scene("s1", imagePaths = listOf("assets/a.png"), clipPaths = listOf("assets/c.mp4"), clipSelected = 0)),
            timeline = Timeline(listOf(clip("a")), subtitles = listOf(TlSubtitle(0, 10, "x"))), appliedJobs = listOf("j1"))
        assertEquals(p, ApiJson.decodeFromString<Project>(ApiJson.encodeToString(p)))
    }
    @Test fun scriptFullNarration() { assertEquals("hook\n\nintro\n\nn1\n\nend", Script(hook = "hook", introduction = "intro", sections = listOf(ScriptSection(narration = "n1")), ending = "end").fullNarration()) }
    @Test fun jobDecodes() {
        val j = ApiJson.decodeFromString<Job>("""{"id":"x","project_id":"p","task":"t2v","status":"running","progress":null,"message":"m","created":1.5,"queue_position":null,"unknown":true}""")
        assertNull(j.progress); assertEquals(JobStatus.RUNNING, j.state)
    }
}

class ParamsTests {
    private val wan = ModelInfo(id = "w", name = "Wan", taskType = "video", supportedResolutions = listOf("1280x704", "704x1280", "832x480", "480x832"), modes = listOf("t2v", "i2v"), installed = true)
    @Test fun resolutionFollowsAspect() {
        assertEquals("704x1280", Params.pickResolution(wan, "9:16")); assertEquals("1280x704", Params.pickResolution(wan, "16:9")); assertEquals("832x480", Params.pickResolution(wan, "16:9", preferSmall = true))
        assertNull(Params.pickResolution(null, "16:9"))
    }
    @Test fun framesAre4kPlus1() {
        for (d in listOf(0.1, 1.0, 2.5, 4.0, 5.0, 30.0)) { val f = Params.framesFor(d); assertEquals(0, (f - 1) % 4); assertTrue(f in 5..121) }
        assertEquals(97, Params.framesFor(4.0)); assertEquals(121, Params.framesFor(60.0))
    }
    @Test fun videoChecks() {
        assertTrue(Params.checkVideo(wan, "t2v", "832x480", 49, false).isEmpty())
        assertTrue(Params.checkVideo(wan, "i2v", "832x480", 49, false).any { "source image" in it })
        assertTrue(Params.checkVideo(wan, "t2v", "1920x1080", 49, false).any { "Resolution" in it })
        assertTrue(Params.checkVideo(wan, "t2v", "832x480", 48, false).any { "4k+1" in it })
        assertTrue(Params.checkVideo(wan.copy(installed = false), "t2v", "832x480", 49, false).any { "not installed" in it })
        assertTrue(Params.checkVideo(wan.copy(modes = listOf("t2v")), "i2v", "832x480", 49, true).any { "does not support" in it })
        assertTrue(Params.checkVideo(null, "t2v", null, 49, false).isNotEmpty())
    }
    @Test fun scenePromptCombinesFields() {
        val p = Params.scenePrompt(Scene("s", visualPrompt = "a boat", lighting = "golden", cameraMovement = "dolly in", environment = "harbour"), Brief(style = "Cinematic"), References(palette = listOf("#FFB347")))
        assertTrue(listOf("a boat", "golden lighting", "camera: dolly in", "Cinematic style", "#FFB347", "harbour").all { it in p })
        assertFalse("camera:" in Params.scenePrompt(Scene("s", visualPrompt = "x"), Brief(), References()))
    }
    @Test fun paramsJsonKeysMatchServerContract() {
        val v = Params.video("p", "832x480", 49, 20, 7, "bad", "up1")
        assertEquals(setOf("prompt", "resolution", "num_frames", "steps", "fps", "negative_prompt", "seed", "image_upload_id"), v.keys)
        assertEquals(24, v["fps"]!!.jsonPrimitive.int)
        assertEquals("idea", Params.script(Brief(idea = "idea"))["brief"]!!.jsonObject["idea"]!!.jsonPrimitive.content)
        assertTrue("duration_s" in Params.briefJson(Brief()))
    }
    @Test fun subtitlesCoverNarrationWindow() {
        val s = Params.subtitlesFromNarration("one two three four five six seven eight nine ten eleven twelve thirteen fourteen", 1000, 6000, 20)
        assertTrue(s.size > 1); assertEquals(1000, s.first().startMs); assertTrue(kotlin.math.abs(s.last().endMs - 7000) <= 2); assertTrue(s.all { it.text.length <= 20 })
        assertTrue(Params.subtitlesFromNarration("", 0, 1000).isEmpty())
    }
}

class AspectAwareCapsTests {
    // models the measured MediaTek encoder: landscape up to 2560x1440, height capped at 1440
    private val caps = RenderCapabilities(listOf(480, 720, 1080), listOf(24), listOf("16:9", "9:16"), listOf("cut"), true,
        sizeCheck = { a, h -> val (w, hh) = ExportValidation.frameSize(a, h); w <= 2560 && hh <= 1440 })
    @Test fun portrait1080IsRejectedButLandscape1080IsOffered() {
        assertTrue(caps.supports("16:9", 1080)); assertFalse(caps.supports("9:16", 1080)); assertTrue(caps.supports("9:16", 720))
        assertEquals(listOf(480, 720), caps.heightsFor("9:16")); assertEquals(listOf(480, 720, 1080), caps.heightsFor("16:9"))
        assertTrue(ExportValidation.validate(ExportSettings(aspect = "9:16", height = 1080), caps).any { "9:16" in it })
        assertTrue(ExportValidation.validate(ExportSettings(aspect = "16:9", height = 1080), caps).isEmpty())
    }
}
