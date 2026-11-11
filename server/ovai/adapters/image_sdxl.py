"""SDXL text-to-image (diffusers). Real step-based progress."""
from __future__ import annotations
import time, random
from .base import Adapter, AdapterResult, ValidationError, JobCancelled
from ._hf import local_snapshot

RES = {"1024x1024", "1344x768", "768x1344", "1152x896", "896x1152"}


class SdxlAdapter(Adapter):
    key = "image_sdxl"
    def __init__(self): self.pipe = None

    @classmethod
    def available(cls):
        try:
            import diffusers, torch  # noqa
            return True
        except Exception:
            return False

    def task_types(self): return ["t2i"]

    def validate(self, task, params, spec, settings):
        p = dict(params)
        if not str(p.get("prompt", "")).strip(): raise ValidationError("prompt required")
        res = p.get("resolution", "1024x1024")
        if res not in RES: raise ValidationError(f"resolution must be one of {sorted(RES)}")
        p["resolution"] = res
        p["steps"] = int(p.get("steps", 30))
        if not 5 <= p["steps"] <= 80: raise ValidationError("steps must be 5..80")
        p["guidance"] = float(p.get("guidance", 6.5))
        p["seed"] = int(p["seed"]) if p.get("seed") is not None else random.randint(0, 2**31 - 1)
        p["count"] = int(p.get("count", 1))
        if not 1 <= p["count"] <= 4: raise ValidationError("count must be 1..4")
        p["negative_prompt"] = p.get("negative_prompt", "")
        return p

    def unload(self): self.pipe = None

    def parameter_schema(self, task, spec):
        return {"resolution": sorted(RES), "steps": [5, 80], "guidance": [1, 15], "seed": "int", "count": [1, 4], "negative_prompt": True}

    def run(self, task, p, spec, ctx):
        import torch
        from diffusers import StableDiffusionXLPipeline
        t0 = time.time()
        if self.pipe is None:
            ctx.model_manager.claim(self.key); ctx.report(None, "loading SDXL")
            self.pipe = StableDiffusionXLPipeline.from_pretrained(local_snapshot(spec.repo, None), torch_dtype=torch.float16, variant="fp16", use_safetensors=True).to("cuda")
        w, h = map(int, p["resolution"].split("x"))
        outs = []
        for i in range(p["count"]):
            seed = p["seed"] + i
            def cb(pipe, step, ts, kw, i=i):
                if ctx.is_cancelled(): raise JobCancelled()
                ctx.report((i + (step + 1) / p["steps"]) / p["count"], f"image {i+1}/{p['count']} step {step+1}/{p['steps']}")
                return kw
            img = self.pipe(prompt=p["prompt"], negative_prompt=p["negative_prompt"] or None, width=w, height=h, num_inference_steps=p["steps"],
                            guidance_scale=p["guidance"], generator=torch.Generator("cuda").manual_seed(seed), callback_on_step_end=cb).images[0]
            name = f"image_{i}_seed{seed}.png"; img.save(ctx.out_dir / name); outs.append(name)
        return AdapterResult(outputs=outs, info={"seconds": round(time.time() - t0, 2), "peak_vram_gb": round(torch.cuda.max_memory_allocated() / 1e9, 2), "seed": p["seed"]})
