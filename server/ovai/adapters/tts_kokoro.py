"""Kokoro-82M narration. Voices/languages are derived from the voices actually present in the local snapshot."""
from __future__ import annotations
import time
from pathlib import Path
from .base import Adapter, AdapterResult, ValidationError
from ._hf import local_snapshot

# Kokoro lang codes (from the model card). 'a' American EN, 'b' British EN, 'e' ES, 'f' FR, 'h' HI, 'i' IT, 'p' PT-BR, 'j' JA, 'z' ZH
PREFIX_LANG = {"a": ("a", "en-US"), "b": ("b", "en-GB"), "e": ("e", "es"), "f": ("f", "fr-FR"), "h": ("h", "hi"),
               "i": ("i", "it"), "p": ("p", "pt-BR"), "j": ("j", "ja"), "z": ("z", "zh")}
SR = 24000


def installed_voices(snapshot: Path) -> list[dict]:
    out = []
    for f in sorted((snapshot / "voices").glob("*.pt")):
        name = f.stem
        if name[0] in PREFIX_LANG:
            code, tag = PREFIX_LANG[name[0]]
            out.append({"id": name, "lang_code": code, "language": tag, "gender": "female" if name[1] == "f" else "male", "name": name[3:]})
    return out


def lang_supported(code: str) -> bool:
    """j/z need extra python packages; report honestly instead of assuming."""
    import importlib.util as u
    if code == "j": return u.find_spec("misaki") is not None and u.find_spec("pyopenjtalk") is not None
    if code == "z": return u.find_spec("misaki") is not None and u.find_spec("jieba") is not None and u.find_spec("pypinyin") is not None
    return True


class KokoroAdapter(Adapter):
    key = "tts_kokoro"
    def __init__(self): self.pipes = {}

    @classmethod
    def available(cls):
        try:
            import kokoro  # noqa
            return True
        except Exception:
            return False

    def task_types(self): return ["tts"]

    def validate(self, task, params, spec, settings):
        p = dict(params)
        if not str(p.get("text", "")).strip(): raise ValidationError("text required")
        if len(p["text"]) > 20000: raise ValidationError("text too long (max 20000 chars)")
        p["voice"] = p.get("voice", "af_heart")
        p["speed"] = float(p.get("speed", 1.0))
        if not 0.5 <= p["speed"] <= 2.0: raise ValidationError("speed must be 0.5..2.0")
        if not p["voice"][:1] in PREFIX_LANG or p["voice"][1:2] not in "fm": raise ValidationError("unknown voice id")
        if not lang_supported(PREFIX_LANG[p["voice"][0]][0]): raise ValidationError("language support packages not installed on this server")
        return p

    def unload(self): self.pipes = {}

    def run(self, task, p, spec, ctx):
        import numpy as np, soundfile as sf, torch
        from kokoro import KPipeline
        t0 = time.time()
        snap = Path(local_snapshot(spec.repo, None))
        if not (snap / "voices" / f"{p['voice']}.pt").exists(): raise ValidationError(f"voice {p['voice']} is not installed")
        code = PREFIX_LANG[p["voice"][0]][0]
        if code not in self.pipes:
            ctx.model_manager.claim(self.key); ctx.report(None, "loading Kokoro")
            self.pipes[code] = KPipeline(lang_code=code, repo_id=spec.repo, device="cuda" if torch.cuda.is_available() else "cpu")
        chunks, segs = [], []
        pos = 0.0
        for gs, ps, audio in self.pipes[code](p["text"], voice=str(snap / "voices" / f"{p['voice']}.pt"), speed=p["speed"]):
            ctx.check_cancel()
            a = audio.detach().cpu().numpy() if hasattr(audio, "detach") else np.asarray(audio)
            chunks.append(a); segs.append({"text": gs, "start": round(pos, 3), "end": round(pos + len(a) / SR, 3)}); pos += len(a) / SR
            ctx.report(None, f"synthesised {pos:.1f}s")
        if not chunks: raise RuntimeError("TTS produced no audio")
        name = "narration.wav"
        sf.write(str(ctx.out_dir / name), np.concatenate(chunks), SR)
        return AdapterResult(outputs=[name], data={"duration_s": round(pos, 3), "segments": segs, "sample_rate": SR},
                             info={"seconds": round(time.time() - t0, 2), "voice": p["voice"]})
