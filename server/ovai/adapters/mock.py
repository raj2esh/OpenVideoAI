"""TEST DOUBLES. These return synthetic output and are NOT real model inference. Enabled only with OVAI_MOCK=1."""
from __future__ import annotations
import time, subprocess, json, struct, wave, math
from .base import Adapter, AdapterResult, ValidationError
from ..ffmpeg_util import ffmpeg_path


class MockLlm(Adapter):
    key = "mock_llm"
    def task_types(self): return ["script", "storyboard", "enhance_prompt", "captions"]
    def validate(self, task, params, spec, settings):
        if task in ("script", "storyboard") and not str((params.get("brief") or {}).get("idea", "")).strip(): raise ValidationError("brief.idea required")
        return dict(params)
    def run(self, task, p, spec, ctx):
        ctx.report(None, "mock generating"); time.sleep(float(p.get("_sleep", 0.05)))
        idea = (p.get("brief") or {}).get("idea", p.get("prompt", ""))
        if task == "script":
            return AdapterResult(data={"title": f"MOCK: {idea}", "hook": "hook", "introduction": "intro", "sections": [{"heading": "A", "narration": "n", "scene_description": "d"}], "ending": "end", "call_to_action": None})
        if task == "storyboard":
            sc = [{"scene_id": f"s{i}", "title": f"Scene {i}", "description": "d", "narration": f"Narration {i}.", "visual_prompt": f"{idea}, shot {i}", "camera_movement": "static",
                   "subject_movement": "", "lighting": "soft", "environment": "", "duration_s": 3, "transition": "fade", "required_assets": []} for i in (1, 2, 3)]
            return AdapterResult(data={"title": f"MOCK: {idea}", "hook": "", "scenes": sc, "call_to_action": None})
        if task == "captions": return AdapterResult(data={"lines": [s for s in p["narration"].split(".") if s.strip()]})
        return AdapterResult(data={"prompt": f"MOCK enhanced: {p['prompt']}"})


class MockImage(Adapter):
    key = "mock_image"
    def task_types(self): return ["t2i"]
    def validate(self, task, params, spec, settings):
        if not str(params.get("prompt", "")).strip(): raise ValidationError("prompt required")
        return dict(params)
    def run(self, task, p, spec, ctx):
        from PIL import Image, ImageDraw
        ctx.report(None, "mock image"); im = Image.new("RGB", (1024, 1024), (60, 40, 30)); ImageDraw.Draw(im).text((40, 40), "MOCK " + p["prompt"][:60], fill=(255, 179, 71))
        im.save(ctx.out_dir / "image_0.png"); return AdapterResult(outputs=["image_0.png"])


class MockVideo(Adapter):
    key = "mock_video"
    def task_types(self): return ["t2v", "i2v"]
    def validate(self, task, params, spec, settings):
        if not str(params.get("prompt", "")).strip(): raise ValidationError("prompt required")
        p = dict(params); nf = int(p.get("num_frames", 49))
        if (nf - 1) % 4: raise ValidationError("num_frames must be 4k+1")
        p["num_frames"] = nf; p["steps"] = int(p.get("steps", 4)); return p
    def run(self, task, p, spec, ctx):
        steps = p["steps"]
        for s in range(steps):
            ctx.check_cancel(); time.sleep(float(p.get("_sleep", 0.02))); ctx.report((s + 1) / steps, f"mock step {s+1}/{steps}")
        w, h = map(int, p.get("resolution", "832x480").split("x")); dur = p["num_frames"] / 24
        out = ctx.out_dir / "clip_mock.mp4"
        subprocess.run([ffmpeg_path(), "-y", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", f"testsrc2=s={w}x{h}:r=24:d={dur:.3f}", "-c:v", "libx264", "-pix_fmt", "yuv420p", str(out)], check=True)
        return AdapterResult(outputs=["clip_mock.mp4"], info={"mock": True})


class MockTts(Adapter):
    key = "mock_tts"
    def task_types(self): return ["tts"]
    def validate(self, task, params, spec, settings):
        if not str(params.get("text", "")).strip(): raise ValidationError("text required")
        return dict(params)
    def run(self, task, p, spec, ctx):
        dur = max(1.0, len(p["text"]) / 15); sr = 24000; out = ctx.out_dir / "narration.wav"
        with wave.open(str(out), "wb") as w:
            w.setnchannels(1); w.setsampwidth(2); w.setframerate(sr)
            w.writeframes(b"".join(struct.pack("<h", int(8000 * math.sin(2 * math.pi * 220 * i / sr))) for i in range(int(sr * dur))))
        return AdapterResult(outputs=["narration.wav"], data={"duration_s": dur, "segments": [{"text": p["text"], "start": 0, "end": dur}], "sample_rate": sr}, info={"mock": True})
