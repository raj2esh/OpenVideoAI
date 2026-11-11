# Known limitations (read before relying on this)

**Hardware:** video generation needs an NVIDIA GPU server you control. Wan2.2 TI2V-5B used **34 GB VRAM** here (A6000 48 GB). Smaller cards will fall back to CPU offload (very slow) or fail with a clear error.
A 5 s 832x480 clip took ~3 minutes; I2V took 7 minutes when offload kicked in. Nothing is "unlimited": it is bounded by your GPU time, disk (models ≈ 55 GB) and electricity.

**Not implemented**
* **Mode C – on-device LLM / local inference on the phone.** Evaluated (llama.cpp/GGUF, ONNX Runtime, MediaPipe) but **not built**; the app says video generation requires a GPU server and has no on-device generation. Script/storyboard also need the server.
* **Music generation.** No properly-licensed model was adopted (MusicGen weights are CC-BY-NC; Stable Audio Open is gated/community). Music/SFX are **import only**.
* **Other video models** (Wan2.2 A14B, LTX-2, CogVideoX, HunyuanVideo, LongCat) are in the registry as "no adapter"; only Wan2.2 TI2V-5B is wired up. ComfyUI is not integrated (adapter interface leaves room).
* **Character consistency** is not guaranteed; reference images are stored and folded into prompts, only image→video conditions on one start frame.
* Talking-character video and AI-assisted editing of *existing* video (beyond manual editing) are not implemented.
* Frame-rate conversion (25/30/50/60) and cross-fade/wipe transitions exist only in the **server** renderer; the on-device renderer keeps source fps and offers cut + dip-to-black.
* Editor preview doesn't show transitions/rotation/crop/overlays (applied at export); no waveform display; no drag-to-trim handles (sliders instead); playhead is set by tapping the ruler.
* Subtitle timing is proportional to text length, not aligned to audio.

**Unverified:** see TEST_REPORT §5 (pickers, share, inspector effects on device, remote-consent dialog, HTTPS, reconnect after network loss, real-LAN discovery, release build, other devices).

**Licensing / privacy caveats**
* **SDXL is OpenRAIL++ (open weights with use restrictions), not unrestricted open source.** Kokoro's phonemizer stack (espeak-ng, GPL) and the FFmpeg binary used by the server (a GPL build with libx264) run **server-side only**; nothing GPL is in the APK. If you redistribute the server, review those licences.
* Cleartext HTTP is permitted in the network-security config because LAN servers are usually plain HTTP; the app enforces https for non-private hosts in code (unit-tested, not tested against a real TLS server).
* The dev server token lives in `~/Secrets/openvideoai/` and `~/RJ/OpenVideoAI/secrets/` — regenerate it for any real deployment.
* During QA one screenshot captured a personal app (my tap landed while the phone was in use). It was only ever saved to a local scratch folder and was deleted immediately; nothing from the phone beyond my own exports was copied to the server.
