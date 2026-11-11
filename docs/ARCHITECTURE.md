# Architecture

```
Android app (Kotlin, Compose, Clean-ish layering)                    GPU server (Python / FastAPI)
┌──────────────────────────────────────────────┐   REST + WS    ┌────────────────────────────────────────────┐
│ ui/        Compose screens, Reel design system│ ─────────────► │ app.py   routes, auth, uploads, WS/SSE     │
│ ui/AppViewModel  orchestration, job applying  │ ◄───────────── │ jobs.py  SQLite queue, state machine,      │
│ domain/    pure Kotlin: Project, Timeline ops,│  job events    │          cancel/retry, restart recovery    │
│            History(undo), export validation,  │                │ adapters/ one per model family (base ABC)  │
│            Params builders, job state machine │                │   llm_qwen  image_sdxl  video_wan          │
│ data/api   OkHttp client, WS, URL policy,     │                │   tts_kokoro  (+ mock_* test doubles)      │
│            LAN discovery                      │                │ model_manager.py  1 resident heavy model,  │
│ data/store ProjectStore (atomic JSON files),  │                │          OOM recovery, idle unload         │
│            SettingsStore (Keystore-AES token) │                │ composer.py  Timeline → ffmpeg + progress  │
│ data/render Media3 Transformer exporter,      │                │ registry.py  model metadata/installed/compat│
│            MediaCodec capability probe        │                │ system.py    GPU/RAM/disk (measured only)   │
└──────────────────────────────────────────────┘                └────────────────────────────────────────────┘
```
**Model categories are separate** (LLM, image, video, audio, composition); the LLM never "generates video". The app talks only to the documented API (`API.md`).

**Key decisions**
* *Two renderers.* On-device Media3 Transformer (MediaCodec H.264/AAC, nothing leaves the phone; cut + dip-to-black, source fps) and server FFmpeg (all fps, xfade transitions, burned subtitles). Capabilities come from `MediaCodecList` / `/v1/capabilities`; unsupported options are not shown (e.g. portrait 1080p on this phone's encoder).
* *Timeline model is pure Kotlin* (`domain/Timeline.kt`), unit-tested, with two time models: overlapping (FFmpeg xfade) and non-overlapping (Media3); undo/redo is an immutable `History`.
* *Honest progress.* `progress` is nullable end-to-end; UI shows an indeterminate bar rather than a made-up percentage.
* *Idempotent result handling.* Finished jobs are applied to a project exactly once (`Project.appliedJobs`), including after app restart/reconnect (`syncJobs` + `reconcile`).
* *One heavy model at a time.* `ModelManager.claim()` unloads the previous model; OOM → unload and retry with CPU offload; idle unload frees VRAM after 5 min (configurable).
* *Privacy.* Projects in app-private storage; token encrypted with an Android Keystore AES-GCM key; no analytics; `https` required for non-private hosts; consent dialog before uploading media to a non-local server; remote servers need a token; WS auth header-only; downloads/uploads only through allow-lists/validated uploads.
* *Security of the server.* Upload magic-byte validation + size limit, no arbitrary file reads, token never logged, params bounded (frames, pixels, tokens), disk-space check.
