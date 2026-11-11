"""Wan2.2 TI2V-5B text/image-to-video via diffusers. Real step-based progress; OOM recovery with CPU offload."""
from __future__ import annotations
import time, random
from .base import Adapter, AdapterResult, ValidationError, JobCancelled
from ._hf import local_snapshot
from ..model_manager import is_oom, free_cuda

NATIVE = {"1280x704", "704x1280", "832x480", "480x832"}
FPS = 24


class WanAdapter(Adapter):
    key = "video_wan"
    def __init__(self):
        self.pipe = None; self.i2v = None; self.offload = False

    @classmethod
    def available(cls):
        try:
            import diffusers
            from diffusers import WanPipeline  # noqa
            return True
        except Exception:
            return False

    def task_types(self): return ["t2v", "i2v"]

    def validate(self, task, params, spec, settings):
        p = dict(params)
        if not str(p.get("prompt", "")).strip(): raise ValidationError("prompt required")
        res = p.get("resolution", "832x480")
        if res not in NATIVE: raise ValidationError(f"resolution must be one of {sorted(NATIVE)}")
        w, h = map(int, res.split("x"))
        if w * h > settings.max_pixels: raise ValidationError("resolution exceeds server max_pixels limit")
        p["resolution"] = res
        nf = int(p.get("num_frames", 49))
        if (nf - 1) % 4 != 0: raise ValidationError("num_frames must be 4k+1 (e.g. 25, 49, 81, 121)")
        if not 5 <= nf <= min(settings.max_frames, 121): raise ValidationError(f"num_frames must be 5..{min(settings.max_frames,121)}")
        p["num_frames"] = nf
        if int(p.get("fps", FPS)) != FPS: raise ValidationError("this model is trained for 24 fps; other frame rates are not supported")
        p["fps"] = FPS
        p["steps"] = int(p.get("steps", 30))
        if not 10 <= p["steps"] <= 60: raise ValidationError("steps must be 10..60")
        p["guidance"] = float(p.get("guidance", 5.0))
        p["seed"] = int(p["seed"]) if p.get("seed") is not None else random.randint(0, 2**31 - 1)
        p["negative_prompt"] = p.get("negative_prompt", "")
        if task == "i2v" and not p.get("image_upload_id"): raise ValidationError("image_upload_id required for i2v")
        if task == "t2v" and p.get("image_upload_id"): raise ValidationError("t2v does not accept an image")
        return p

    def parameter_schema(self, task, spec):
        return {"resolution": sorted(NATIVE), "num_frames": "4k+1, 5..121", "fps": [24], "steps": [10, 60], "guidance": [1, 12],
                "seed": "int", "negative_prompt": True, "image_upload_id": "i2v only"}

    def unload(self): self.pipe = self.i2v = None

    def _load(self, spec, ctx):
        import torch
        from diffusers import WanPipeline, AutoencoderKLWan
        ctx.model_manager.claim(self.key); ctx.report(None, "loading Wan2.2 TI2V-5B")
        path = local_snapshot(spec.repo, None)
        vae = AutoencoderKLWan.from_pretrained(path, subfolder="vae", torch_dtype=torch.float32)
        self.pipe = WanPipeline.from_pretrained(path, vae=vae, torch_dtype=torch.bfloat16)
        if self.offload: self.pipe.enable_model_cpu_offload()
        else: self.pipe.to("cuda")

    def run(self, task, p, spec, ctx):
        import torch
        from diffusers.utils import export_to_video, load_image
        t0 = time.time()
        for attempt in range(2):
            try:
                if self.pipe is None: self._load(spec, ctx)
                w, h = map(int, p["resolution"].split("x"))
                def cb(pipe, step, ts, kw):
                    if ctx.is_cancelled(): raise JobCancelled()
                    ctx.report((step + 1) / p["steps"], f"denoising step {step+1}/{p['steps']}")
                    return kw
                torch.cuda.reset_peak_memory_stats()
                args = dict(prompt=p["prompt"], negative_prompt=p["negative_prompt"] or None, height=h, width=w, num_frames=p["num_frames"],
                            guidance_scale=p["guidance"], num_inference_steps=p["steps"], generator=torch.Generator("cuda").manual_seed(p["seed"]),
                            callback_on_step_end=cb)
                if task == "i2v":
                    from diffusers import WanImageToVideoPipeline
                    if self.i2v is None: self.i2v = WanImageToVideoPipeline.from_pipe(self.pipe)
                    img = load_image(str(ctx.resolve_upload(p["image_upload_id"]))).convert("RGB").resize((w, h))
                    frames = self.i2v(image=img, **args).frames[0]
                else:
                    frames = self.pipe(**args).frames[0]
                ctx.report(None, "encoding mp4")
                name = f"clip_seed{p['seed']}.mp4"
                export_to_video(frames, str(ctx.out_dir / name), fps=FPS)
                return AdapterResult(outputs=[name], info={"seconds": round(time.time() - t0, 1), "peak_vram_gb": round(torch.cuda.max_memory_allocated() / 1e9, 2),
                                     "frames": len(frames), "resolution": p["resolution"], "seed": p["seed"], "cpu_offload": self.offload})
            except JobCancelled:
                raise
            except Exception as e:
                if is_oom(e) and attempt == 0 and not self.offload:
                    ctx.report(None, "out of GPU memory - retrying with CPU offload (slower)")
                    self.unload(); free_cuda(); self.offload = True; continue
                if is_oom(e):
                    raise RuntimeError("GPU out of memory even with CPU offload. Lower the resolution/frames or free other GPU processes.") from e
                raise
