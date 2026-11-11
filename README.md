# OpenVideo AI

Free, open, no-watermark AI video studio for Android. The phone is the studio (projects, storyboard, timeline editor, MP4 export); a **GPU server you control** runs the open models.
Native Kotlin + Jetpack Compose app, Python/FastAPI server. No accounts, no analytics, no paid APIs.

* APK: `app/build/outputs/apk/debug/app-debug.apk` (debug build, 17 MB) · Server: `server/` · Docs: `docs/`
* Start here: `docs/DEPLOYMENT.md` → `docs/API.md` → `docs/ARCHITECTURE.md`. Honest status: `docs/TEST_REPORT.md`, `docs/REAL_INFERENCE_REPORT.md`, `docs/KNOWN_LIMITATIONS.md`.

## Definition of done — status
| Criterion | Status |
|---|---|
| Android app builds | ✅ debug APK built and installed on a vivo V2312 (Android 15) |
| Connects to a configured inference server | ✅ real server, Bearer auth, over a tunnel (LAN discovery protocol only tested on loopback) |
| An open LLM generates scripts | ✅ Qwen3-8B (Apache-2.0), real |
| Storyboard | ✅ real, structured, editable on the phone |
| Backend exposes installed models | ✅ `/v1/models` with licences, size, VRAM, installed/compat |
| A real video model generates a clip | ✅ Wan2.2 TI2V-5B T2V + I2V, real (34 GB VRAM; 77–163 s per clip) |
| Clips can be previewed | ✅ native Media3 player |
| Audio incorporated | ✅ Kokoro narration (real) + audio import (import UI not exercised on device) |
| Timeline assembles a video | ✅ on-device and server render verified |
| MP4 export | ✅ H.264+AAC 720p/1440p (device), 480p (server) — probed files |
| Projects persist | ✅ survived app reinstall |
| Licences documented | ✅ `docs/MODEL_LICENSES.md` |
| No mandatory paid API | ✅ |
| Honest test results | ✅ incl. what is **not** verified |

**Not done / not verified** (details in `docs/KNOWN_LIMITATIONS.md`): on-device LLM inference (Mode C), music generation, other video-model adapters, ComfyUI, automated device tests, release build, Photo Picker/SAF/share flows on device, HTTPS against real TLS, real-LAN discovery.
