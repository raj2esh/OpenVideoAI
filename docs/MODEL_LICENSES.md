# Model research & licence inventory

Verified 2026-11-10 against the Hugging Face API (licence tag + file sizes) and model cards. "HF tag" is what the repository declares; always read the actual licence text before commercial use.
**Open source** = OSI-style licence · **Open weights** = weights downloadable, use restrictions · **Community** = custom licence with conditions · **Restricted** = non-commercial.

## Used by this product (installed & tested)
| Task | Model | Repo | HF licence | Class | Size | Measured VRAM | Notes |
|---|---|---|---|---|---|---|---|
| LLM | Qwen3-8B | Qwen/Qwen3-8B | Apache-2.0 | open source | 16.4 GB | n/m (≈17 GB resident) | thinking mode disabled for JSON output |
| Video (T2V + I2V) | Wan2.2 TI2V-5B (Diffusers) | Wan-AI/Wan2.2-TI2V-5B-Diffusers | Apache-2.0 | open source | 34.2 GB (fp32 repo; run bf16) | **34.1 GB** @832x480x49f | 720p@24 fps, ≤121 frames |
| Image | Stable Diffusion XL base 1.0 | stabilityai/stable-diffusion-xl-base-1.0 | CreativeML OpenRAIL++-M | **open weights** (use restrictions) | 6.5 GB (fp16 files only) | **17.2 GB** @1344x768 | not "unrestricted open source" |
| TTS | Kokoro-82M | hexgrad/Kokoro-82M | Apache-2.0 | open source | 0.35 GB | small | 54 voices installed; en-US/en-GB/es/fr/hi/it/pt-BR usable; **ja/zh need extra packages and are reported unsupported** |

Server-side tooling with its own licences: FFmpeg (the imageio-ffmpeg static build is **GPL** with libx264), espeak-ng (GPL, phonemizer), spaCy `en_core_web_sm` (MIT). None ship in the APK.
APK dependencies: Jetpack Compose/Media3 (Apache-2.0), OkHttp (Apache-2.0), kotlinx (Apache-2.0).

## Evaluated, not adopted
| Model | HF licence | Class | Size | Why not used |
|---|---|---|---|---|
| Wan2.2 T2V/I2V-A14B | Apache-2.0 | open source | 126 GB each | needs far more VRAM/disk; adapter not written |
| LTX-2 | "other" (LTX licence) | community | 314 GB | custom terms (revenue thresholds) – read before use; huge |
| CogVideoX1.5-5B | "other" | community | 31 GB | custom licence |
| HunyuanVideo | "other" (Tencent Community) | community | 40 GB | territorial restrictions reported (EU/UK/KR) — verify; not Apache |
| LongCat-Video | MIT | open source | 83 GB | candidate for later; no adapter |
| Mochi-1 | Apache-2.0 | open source | 134 GB | too large |
| FLUX.1 [schnell] | Apache-2.0 | open source | 58 GB | repo is gated (needs HF login/consent) |
| SD 3.5 Medium | Stability Community | community | 49 GB | gated, community licence |
| Qwen3-14B / Qwen3-30B-A3B | Apache-2.0 | open source | 30 / 61 GB | same adapter works for Qwen3-14B; not installed |
| Mistral-Small-3.2-24B | Apache-2.0 | open source | 96 GB | not installed |
| Gemma-3-12B | Gemma terms | community | 24 GB | custom terms + manual gating |
| Piper voices | MIT (per-voice varies) | open weights | 12 GB | no adapter |
| MusicGen small | CC-BY-NC-4.0 | **restricted** | 5.8 GB | non-commercial; music is import-only |
| Stable Audio Open 1.0 | "other" | community | 16 GB | gated/community |

Other sources disagreed on LTX-2 and HunyuanVideo terms (blog posts quoted different licences) — the table follows the repository tags; treat these two as "verify before use".
The model list the app shows comes from `GET /v1/models` (same data as `server/ovai/registry.py`); the app displays each licence and links the model card. Users must comply with each model's licence.
