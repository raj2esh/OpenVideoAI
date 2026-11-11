# Real inference verification report

Everything below was **measured on real hardware with real model weights** (no mock adapters). Raw data: `real_inference/run3_successful/results.json`
(+ outputs), and the earlier failed runs in `real_inference/earlier_failed_runs/`.

**Hardware / software:** himtenduh, NVIDIA RTX A6000 48 GB (GPU 6 only, `CUDA_VISIBLE_DEVICES=6`), torch 2.14.1+cu126, diffusers 0.42.1, transformers 5.22.2, 2026-11-10.
Client for run 3: `server/scripts/real_inference.py`, which talks to the live server over HTTP exactly like the app (Bearer-token auth on).

## Run 3 — scripted, all 7 stages passed

| # | Stage | Model | Parameters | Time (server-measured) | Output | Peak VRAM |
|---|---|---|---|---|---|---|
| 1 | Script | Qwen3-8B (bf16) | brief: "20 s explainer about ocean tides", max 1500 tok | 23.6 s, 335 new tokens, 1 attempt | valid JSON script, 3 sections | n/m |
| 2 | Storyboard | Qwen3-8B | same brief + script, max 3000 tok | 40.7 s, 897 tokens, 1 attempt | 4 scenes, all required fields | n/m |
| 3 | Image | SDXL base 1.0 (fp16) | 1344x768, 25 steps, seed 1234 | 10.4 s | 1,472,832 B PNG | 17.2 GB |
| 4 | Text→video | Wan2.2 TI2V-5B (bf16) | 832x480, 49 frames (2.04 s @24 fps), 30 steps, seed 7 | 77.1 s | 118,062 B MP4 | 34.1 GB |
| 5 | Image→video | Wan2.2 TI2V-5B | 832x480, 49 frames, 25 steps, seed 11, start image = stage-3 output | **418.2 s** | 152,257 B MP4 | 27.1 GB (**CPU offload was active**) |
| 6 | Speech | Kokoro-82M, voice `af_heart` | 213 chars, speed 1.0 | 0.21 s | 656,444 B WAV, 13.7 s of audio | n/m |
| 7 | Compose | FFmpeg (server) | 2 clips + fade 0.5 s + narration (fade in/out) + 2 burned-in subtitles, 720p/30 | 4.19 s | 988,949 B MP4, 3.54 s, 1280x720 | — |

(n/m = not measured.) Frames were extracted and inspected by eye: the T2V clip shows the planet/moon scene from the storyboard prompt; the composed
video shows the I2V clip with the burned-in subtitle "Pulled by the moon" (`run3_successful/f_final.png`).

### Findings worth knowing
* **Wan2.2 TI2V-5B needs ~34 GB VRAM** for 832x480x49 frames in bf16 without offload — more than my pre-measurement estimate of 24 GB. The registry now says 34 (`vram_measured`).
* **Stage 5 ran with `cpu_offload=True`** (7× slower). The adapter's OOM-recovery path (unload → retry with `enable_model_cpu_offload`) was triggered. The exact OOM message was not captured, so
  the root cause (T2V pipeline + I2V pipeline resident together, or fragmentation) is **unverified**. In the later app-driven runs a 121-frame T2V ran without offload (162.8 s, 33.9 GB).
* Narration of 213 chars took 0.21 s; subtitle timing is derived from text length, not from forced alignment.

## Earlier runs (kept for honesty)
* **Run 1** — script/storyboard/T2V OK. Image failed (`IncompleteSnapshotError`: my fp16-only SDXL download is intentionally partial; fixed by resolving the snapshot directory directly).
  TTS failed (Kokoro was given a path instead of a repo id). I2V/compose failed as consequences.
* **Run 2** — SDXL failed (`model_index.json` missing: the CLI dropped my `*.json` include pattern; fetched the configs separately). Kokoro hung loading: its English front-end needs the spaCy model
  `en_core_web_sm`, which can't be downloaded from GitHub on this network (connection reset) and the venv had no pip. Fixed by installing the wheel published at `huggingface.co/spacy/en_core_web_sm`
  (v3.7.1 wheel with spaCy 3.8 – loads fine). The hung job was **auto re-queued after I restarted the server and completed (2.3 s)** — a real test of interrupted-job recovery.

## App-driven end-to-end (vivo V2312, Android 15, via USB; server reached through an SSH tunnel + `adb reverse`)
Driven through the real UI, with the real server:
1. Settings → address `localhost:8765` + token → "Server online · NVIDIA RTX A6000 · API v1 · auth on".
2. Create → brief → **script** by Qwen3-8B (cold model load included) → editable fields on the phone.
3. **Storyboard**: 3 scenes / 15 s, editable per scene.
4. **Clip**: Wan2.2 T2V, 832x480, 121 frames (5 s), 30 steps → **162.8 s, 33.9 GB, no offload**; downloaded to the project and played in the native Media3 player.
5. **Narration** (Kokoro) → **Assemble** timeline (clip + narration + subtitles) → **Split** at 0:02.4 (verified on timeline).
6. **On-device export** (MediaCodec): 720p → probed file: **H.264 High 1280x720 24 fps + AAC-LC 24 kHz mono, 5.04 s, 3.39 MB**, subtitle burned in (`real_inference/device_export_720p_from_phone.mp4`).
   1440p → **2560x1440 H.264 @ ~16 Mbps + AAC**, 10.3 MB (verified; 4K is correctly *not offered* because this phone's encoder tops out at 2560x1440).
7. **Server render from the app** (upload → FFmpeg → download): **852x480 H.264 + AAC stereo 48 kHz, 5.04 s, 714 KB**, server time 2.09 s (`server_export_480p_from_app.mp4`).

## GPU memory behaviour (measured)
After a job the server held 968 MiB; with `OVAI_IDLE_UNLOAD_S=60` the log shows `idle for 60s: unloading tts_kokoro` and VRAM fell to **358 MiB** (bare CUDA context). Default idle timeout is 300 s (0 disables).
A first attempt to verify this exposed that my earlier `kill` hadn't stopped the previous server (it kept 17 GB) and that Kokoro wasn't registered with the model manager — both fixed.
