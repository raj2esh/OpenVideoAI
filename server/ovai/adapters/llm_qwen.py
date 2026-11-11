"""Qwen3 text generation: script, storyboard, prompt enhancement, captions. Real inference via transformers."""
from __future__ import annotations
import time, json
from pydantic import ValidationError as PydValidationError
from .base import Adapter, AdapterResult, RunContext, ValidationError, JobCancelled
from ..schemas import Storyboard, Script, extract_json
from ._hf import local_snapshot

SYSTEM = {
 "script": "You are a professional video scriptwriter. Reply with ONE JSON object only, no prose, with keys: title, hook, introduction, sections (list of {heading, narration, scene_description}), ending, call_to_action (string or null).",
 "storyboard": ("You are a film storyboard artist. Reply with ONE JSON object only, no prose, with keys: title, hook, call_to_action (string or null), "
   "scenes: list of {scene_id (\"s1\",\"s2\",...), title, description, narration, visual_prompt (a self-contained image/video generation prompt describing subject, setting, style), camera_movement, subject_movement, lighting, environment, duration_s (number 2-8), transition (cut|fade|dissolve|wipeleft|slideup), required_assets (list of strings)}."),
 "enhance_prompt": "Rewrite the user's video-generation prompt into one rich, concrete, single-paragraph prompt (subject, action, camera, lighting, style). Reply with the prompt text only.",
 "captions": "Split the narration into short subtitle lines (max 42 chars each). Reply with ONE JSON object: {\"lines\": [string,...]}.",
}


def brief_text(b: dict) -> str:
    keys = ["idea", "topic", "audience", "language", "duration_s", "style", "aspect_ratio", "platform", "voice", "instructions", "workflow"]
    return "\n".join(f"{k}: {b[k]}" for k in keys if b.get(k) not in (None, ""))


class QwenAdapter(Adapter):
    key = "llm_qwen"

    def __init__(self):
        self.model = self.tok = None

    @classmethod
    def available(cls):
        try:
            import transformers, torch  # noqa
            return True
        except Exception:
            return False

    def task_types(self): return ["script", "storyboard", "enhance_prompt", "captions"]

    def validate(self, task, params, spec, settings):
        if task not in self.task_types(): raise ValidationError(f"unsupported task {task}")
        p = dict(params)
        if task == "enhance_prompt":
            if not str(p.get("prompt", "")).strip(): raise ValidationError("prompt required")
        elif task == "captions":
            if not str(p.get("narration", "")).strip(): raise ValidationError("narration required")
        else:
            b = p.get("brief") or {}
            if not str(b.get("idea", "")).strip(): raise ValidationError("brief.idea required")
            p["brief"] = b
        p["max_new_tokens"] = int(min(p.get("max_new_tokens", 2048), settings.max_llm_tokens))
        p["temperature"] = float(p.get("temperature", 0.7))
        if not 0 <= p["temperature"] <= 2: raise ValidationError("temperature out of range")
        return p

    def _load(self, spec, ctx):
        if self.model is not None: return
        import torch
        from transformers import AutoModelForCausalLM, AutoTokenizer
        ctx.model_manager.claim(self.key)
        ctx.report(None, "loading Qwen3 weights")
        path = local_snapshot(spec.repo, getattr(ctx, "models_dir", None))
        self.tok = AutoTokenizer.from_pretrained(path)
        self.model = AutoModelForCausalLM.from_pretrained(path, torch_dtype=torch.bfloat16, device_map="cuda")
        self.model.eval()

    def unload(self):
        self.model = self.tok = None

    def _generate(self, system, user, p, ctx) -> tuple[str, int]:
        import torch
        from transformers import StoppingCriteria, StoppingCriteriaList
        msgs = [{"role": "system", "content": system}, {"role": "user", "content": user}]
        text = self.tok.apply_chat_template(msgs, tokenize=False, add_generation_prompt=True, enable_thinking=False)
        ids = self.tok([text], return_tensors="pt").to(self.model.device)

        class Stop(StoppingCriteria):
            def __call__(s, input_ids, scores, **kw):
                return ctx.is_cancelled()
        with torch.no_grad():
            out = self.model.generate(**ids, max_new_tokens=p["max_new_tokens"], do_sample=p["temperature"] > 0,
                                      temperature=max(p["temperature"], 1e-5), top_p=0.9, stopping_criteria=StoppingCriteriaList([Stop()]))
        ctx.check_cancel()
        new = out[0][ids["input_ids"].shape[1]:]
        return self.tok.decode(new, skip_special_tokens=True), len(new)

    def run(self, task, p, spec, ctx: RunContext) -> AdapterResult:
        t0 = time.time()
        self._load(spec, ctx)
        ctx.report(None, "generating (progress unknown for text generation)")
        if task == "enhance_prompt":
            txt, n = self._generate(SYSTEM[task], p["prompt"], p, ctx)
            return AdapterResult(data={"prompt": txt.strip()}, info={"seconds": round(time.time() - t0, 2), "new_tokens": n})
        user = p.get("narration", "") if task == "captions" else brief_text(p["brief"]) + (("\n\nApproved script:\n" + json.dumps(p["script"])) if p.get("script") else "")
        model_cls = {"script": Script, "storyboard": Storyboard}.get(task)
        total, last_err, txt = 0, "", ""
        for attempt in range(2):
            prompt = user if attempt == 0 else user + f"\n\nYour previous answer was invalid ({last_err}). Reply with valid JSON only."
            txt, n = self._generate(SYSTEM[task], prompt, p, ctx); total += n
            try:
                data = extract_json(txt)
                if model_cls: data = model_cls.model_validate(data).model_dump()
                return AdapterResult(data=data, info={"seconds": round(time.time() - t0, 2), "new_tokens": total, "attempts": attempt + 1})
            except (ValueError, PydValidationError) as e:
                last_err = str(e)[:300]
        raise ValidationError(f"model did not produce valid {task} JSON after 2 attempts: {last_err}")
