"""Model registry: metadata for every known model, plus honest installed/compatibility status."""
from __future__ import annotations
from dataclasses import dataclass, asdict, field
from pathlib import Path
from typing import Optional
import os

# license_class: open_source | open_weights | community | restricted(non-commercial) | api_only
@dataclass
class ModelSpec:
    id: str
    name: str
    family: str
    version: str
    task_type: str                      # llm | image | video | tts | music
    repo: str
    model_card_url: str
    license: str
    license_class: str
    download_size_gb: float
    required_vram_gb: Optional[float]   # None = not measured/unknown
    supported_resolutions: list = field(default_factory=list)   # ["1280x704", ...]
    modes: list = field(default_factory=list)                   # ["t2v","i2v"] / ["script",...]
    runtime: str = "diffusers"
    adapter: Optional[str] = None       # adapter key; None => no adapter implemented
    recommended: bool = False
    mock: bool = False
    notes: str = ""
    vram_measured: bool = False         # True only when we measured it on real hardware


CARD = "https://huggingface.co/"

def _m(**k): return ModelSpec(model_card_url=CARD + k["repo"], **k)

REGISTRY: list[ModelSpec] = [
    _m(id="qwen3-8b", name="Qwen3-8B", family="Qwen3", version="2025-07", task_type="llm", repo="Qwen/Qwen3-8B",
       license="Apache-2.0", license_class="open_source", download_size_gb=16.4, required_vram_gb=18,
       modes=["script", "storyboard", "enhance_prompt", "captions"], runtime="transformers", adapter="llm_qwen", recommended=True,
       notes="Default LLM. bf16 ~16.4GB of weights; thinking mode disabled for structured output."),
    _m(id="wan2.2-ti2v-5b", name="Wan2.2 TI2V-5B", family="Wan2.2", version="2.2", task_type="video",
       repo="Wan-AI/Wan2.2-TI2V-5B-Diffusers", license="Apache-2.0", license_class="open_source", download_size_gb=34.2,
       required_vram_gb=34, vram_measured=True, supported_resolutions=["1280x704", "704x1280", "832x480", "480x832"], modes=["t2v", "i2v"],
       adapter="video_wan", recommended=True,
       notes="Text+image to video, 720p@24fps, up to 121 frames (~5s). Repo is fp32 (34GB); loaded as bf16. Measured peak 33.5GB VRAM at 832x480x49 frames (A6000, no offload); CPU offload is used automatically after an OOM."),
    _m(id="sdxl-base-1.0", name="Stable Diffusion XL base 1.0", family="SDXL", version="1.0", task_type="image",
       repo="stabilityai/stable-diffusion-xl-base-1.0", license="CreativeML OpenRAIL++-M", license_class="open_weights",
       download_size_gb=6.5, required_vram_gb=10, supported_resolutions=["1024x1024", "1344x768", "768x1344"],
       modes=["t2i"], adapter="image_sdxl", recommended=True,
       notes="Open weights with use-based restrictions (OpenRAIL++), NOT unrestricted open source. Only the fp16 UNet/VAE/text-encoder files are downloaded (~6.5GB; the repo itself is ~77GB with fp32+extras)."),
    _m(id="kokoro-82m", name="Kokoro-82M", family="Kokoro", version="1.0", task_type="tts", repo="hexgrad/Kokoro-82M",
       license="Apache-2.0", license_class="open_source", download_size_gb=0.4, required_vram_gb=None,
       modes=["tts"], runtime="kokoro", adapter="tts_kokoro", recommended=True,
       notes="82M-param TTS, runs on CPU or GPU. Phonemizer dependencies (espeak-ng, GPL) run server-side only and are not shipped in the APK."),
    # ---- evaluated, not wired to an adapter ----
    _m(id="wan2.2-t2v-a14b", name="Wan2.2 T2V-A14B", family="Wan2.2", version="2.2", task_type="video", repo="Wan-AI/Wan2.2-T2V-A14B-Diffusers",
       license="Apache-2.0", license_class="open_source", download_size_gb=126.2, required_vram_gb=None, modes=["t2v"],
       notes="Higher quality MoE model; needs far more VRAM/disk. Adapter not implemented."),
    _m(id="wan2.2-i2v-a14b", name="Wan2.2 I2V-A14B", family="Wan2.2", version="2.2", task_type="video", repo="Wan-AI/Wan2.2-I2V-A14B-Diffusers",
       license="Apache-2.0", license_class="open_source", download_size_gb=126.2, required_vram_gb=None, modes=["i2v"],
       notes="Adapter not implemented."),
    _m(id="ltx-2", name="LTX-2", family="LTX", version="2", task_type="video", repo="Lightricks/LTX-2",
       license="LTX custom license (HF tag 'other')", license_class="community", download_size_gb=314.3, required_vram_gb=None, modes=["t2v", "i2v"],
       notes="Custom community license; read terms (revenue thresholds) before use. Adapter not implemented."),
    _m(id="cogvideox1.5-5b", name="CogVideoX1.5-5B", family="CogVideoX", version="1.5", task_type="video", repo="zai-org/CogVideoX1.5-5B",
       license="CogVideoX license (HF tag 'other')", license_class="community", download_size_gb=31.1, required_vram_gb=None, modes=["t2v", "i2v"],
       notes="Custom license. Adapter not implemented."),
    _m(id="hunyuanvideo", name="HunyuanVideo", family="HunyuanVideo", version="1", task_type="video", repo="tencent/HunyuanVideo",
       license="Tencent Hunyuan Community License", license_class="community", download_size_gb=39.8, required_vram_gb=None, modes=["t2v"],
       notes="Community license with territorial restrictions (excludes EU, UK, South Korea per license text - verify). Adapter not implemented."),
    _m(id="longcat-video", name="LongCat-Video", family="LongCat", version="1", task_type="video", repo="meituan-longcat/LongCat-Video",
       license="MIT", license_class="open_source", download_size_gb=83.3, required_vram_gb=None, modes=["t2v", "i2v"],
       notes="MIT licensed; large. Adapter not implemented."),
    _m(id="flux1-schnell", name="FLUX.1 [schnell]", family="FLUX", version="1", task_type="image", repo="black-forest-labs/FLUX.1-schnell",
       license="Apache-2.0", license_class="open_source", download_size_gb=57.8, required_vram_gb=None, modes=["t2i"],
       notes="Apache-2.0 but the HF repo is gated (needs login). Adapter not implemented."),
    _m(id="sd3.5-medium", name="Stable Diffusion 3.5 Medium", family="SD3", version="3.5", task_type="image", repo="stabilityai/stable-diffusion-3.5-medium",
       license="Stability AI Community License", license_class="community", download_size_gb=48.9, required_vram_gb=None, modes=["t2i"],
       notes="Community license, gated. Adapter not implemented."),
    _m(id="qwen3-14b", name="Qwen3-14B", family="Qwen3", version="2025-07", task_type="llm", repo="Qwen/Qwen3-14B", license="Apache-2.0",
       license_class="open_source", download_size_gb=29.6, required_vram_gb=None, modes=["script", "storyboard"], runtime="transformers", adapter="llm_qwen",
       notes="Same adapter as Qwen3-8B (set model id)."),
    _m(id="mistral-small-3.2", name="Mistral-Small-3.2-24B-Instruct", family="Mistral", version="3.2", task_type="llm",
       repo="mistralai/Mistral-Small-3.2-24B-Instruct-2506", license="Apache-2.0", license_class="open_source", download_size_gb=96.1,
       required_vram_gb=None, modes=["script"], runtime="transformers", notes="Adapter not implemented."),
    _m(id="gemma-3-12b", name="Gemma 3 12B IT", family="Gemma", version="3", task_type="llm", repo="google/gemma-3-12b-it",
       license="Gemma Terms of Use", license_class="community", download_size_gb=24.4, required_vram_gb=None, modes=["script"],
       runtime="transformers", notes="Gemma license + manual gating; not Apache. Adapter not implemented."),
    _m(id="piper", name="Piper voices", family="Piper", version="rolling", task_type="tts", repo="rhasspy/piper-voices", license="MIT (per-voice licenses vary)",
       license_class="open_weights", download_size_gb=12.1, required_vram_gb=None, modes=["tts"], runtime="onnx",
       notes="Per-voice licenses differ - check each voice's MODEL_CARD. Adapter not implemented."),
    _m(id="musicgen-small", name="MusicGen small", family="MusicGen", version="1", task_type="music", repo="facebook/musicgen-small",
       license="CC-BY-NC-4.0", license_class="restricted", download_size_gb=5.8, required_vram_gb=None, modes=["music"],
       notes="Non-commercial weights; NOT used. Music is import-only in this product."),
]

MOCK_SPECS = [
    ModelSpec(id=f"mock-{t}", name=f"MOCK {t}", family="mock", version="0", task_type=t, repo="-", model_card_url="", license="n/a (test double)",
              license_class="open_source", download_size_gb=0, required_vram_gb=0, modes={"llm": ["script", "storyboard", "enhance_prompt", "captions"],
              "image": ["t2i"], "video": ["t2v", "i2v"], "tts": ["tts"]}[t],
              supported_resolutions={"video": ["1280x704", "704x1280", "832x480", "480x832"], "image": ["1024x1024"]}.get(t, []),
              runtime="mock", adapter=f"mock_{t}", mock=True, notes="Test double. Produces synthetic output, NOT real inference.")
    for t in ("llm", "image", "video", "tts")
]


def _hf_hub_dir(models_dir: Optional[Path]) -> Path:
    if models_dir:
        return models_dir / "hub"
    hf = os.environ.get("HF_HOME")
    return Path(hf) / "hub" if hf else Path.home() / ".cache/huggingface/hub"


def installed(spec: ModelSpec, models_dir: Optional[Path]) -> bool:
    if spec.mock:
        return True
    d = _hf_hub_dir(models_dir) / ("models--" + spec.repo.replace("/", "--"))
    snaps = d / "snapshots"
    if not snaps.is_dir() or not any(snaps.iterdir()):
        return False
    blobs = d / "blobs"
    if blobs.is_dir() and any(p.name.endswith(".incomplete") for p in blobs.iterdir()):
        return False
    return True


def compatibility(spec: ModelSpec, gpu_list: list[dict], adapter_available: bool) -> dict:
    if not spec.adapter or not adapter_available:
        return {"status": "no_adapter", "reason": "No server adapter implemented for this model."}
    if spec.mock or spec.required_vram_gb in (None, 0):
        return {"status": "compatible", "reason": "No GPU requirement declared."}
    if not gpu_list:
        return {"status": "incompatible", "reason": "No NVIDIA GPU detected."}
    best = max(g["vram_total_mb"] for g in gpu_list) / 1024
    if best >= spec.required_vram_gb:
        return {"status": "compatible", "reason": f"Largest GPU has {best:.0f} GB; model declares ~{spec.required_vram_gb} GB."}
    return {"status": "incompatible", "reason": f"Needs ~{spec.required_vram_gb} GB VRAM, largest GPU has {best:.0f} GB."}


def public(spec: ModelSpec, models_dir, gpu_list, adapter_available) -> dict:
    d = asdict(spec)
    d["installed"] = installed(spec, models_dir)
    d["compatibility"] = compatibility(spec, gpu_list, adapter_available)
    return d
