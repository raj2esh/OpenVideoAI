# Deployment: backend, GPU environment, models

## Requirements
Linux, NVIDIA GPU + driver (tested: RTX A6000 48 GB, driver 580, CUDA 13 driver / cu126 wheels), Python 3.11, ≥ 60 GB free disk for models, internet for the one-time download.
**VRAM:** Wan2.2 TI2V-5B needs ~34 GB at 832x480x49f (measured). Cards < 40 GB will use CPU offload (slow) – see Troubleshooting.

## Install
```bash
cd OpenVideoAI                                  # contains server/, app/, docs/
uv venv --python 3.11 venv                      # or: python3.11 -m venv venv
uv pip install -p venv/bin/python torch torchvision --index-url https://download.pytorch.org/whl/cu126
uv pip install -p venv/bin/python diffusers transformers accelerate sentencepiece ftfy imageio imageio-ffmpeg \
    huggingface_hub safetensors protobuf fastapi "uvicorn[standard]" python-multipart pydantic httpx pytest pytest-asyncio \
    websockets soundfile numpy pillow kokoro "misaki[en]" opencv-python-headless pip
# spaCy English model for Kokoro (GitHub downloads may be blocked; the HF-hosted wheel works):
HF_HOME=$PWD/models venv/bin/hf download spacy/en_core_web_sm en_core_web_sm-any-py3-none-any.whl
cp models/hub/models--spacy--en_core_web_sm/snapshots/*/en_core_web_sm-any-py3-none-any.whl /tmp/en_core_web_sm-3.7.1-py3-none-any.whl
uv pip install --no-deps -p venv/bin/python /tmp/en_core_web_sm-3.7.1-py3-none-any.whl
```
## Models (weights stay outside the APK)
```bash
export HF_HOME=$PWD/models
hf download Qwen/Qwen3-8B                              # 16 GB  Apache-2.0
hf download hexgrad/Kokoro-82M                          # 0.4 GB Apache-2.0
hf download Wan-AI/Wan2.2-TI2V-5B-Diffusers             # 34 GB  Apache-2.0
hf download stabilityai/stable-diffusion-xl-base-1.0 \
   --include "unet/diffusion_pytorch_model.fp16.safetensors" "vae/diffusion_pytorch_model.fp16.safetensors" \
             "text_encoder/model.fp16.safetensors" "text_encoder_2/model.fp16.safetensors"
hf download stabilityai/stable-diffusion-xl-base-1.0 --include "*.json"    # configs (separate call: the CLI dropped it when combined)
hf download stabilityai/stable-diffusion-xl-base-1.0 --include "*.txt"
```
Review each licence (`MODEL_LICENSES.md`). `GET /v1/models` shows installed/compatible status.

## Run
```bash
head -c 24 /dev/urandom | base64 | tr '+/' '-_' > secrets/ovai_token && chmod 600 secrets/ovai_token
OVAI_TOKEN_FILE=secrets/ovai_token server/run_server.sh <gpu_index>      # listens on 0.0.0.0:8765, UDP discovery on 8766
```
Environment: `OVAI_TOKEN`, `OVAI_PORT`, `OVAI_DATA_DIR` (jobs.db, uploads, outputs), `OVAI_MODELS_DIR`, `OVAI_MAX_UPLOAD_MB` (200), `OVAI_MAX_FRAMES`, `OVAI_MAX_PIXELS`, `OVAI_MAX_LLM_TOKENS`, `OVAI_MIN_FREE_DISK_GB`, `OVAI_IDLE_UNLOAD_S` (300; 0 = never), `OVAI_DISCOVERY=0`, `OVAI_MOCK=1` (test doubles only).
Without `OVAI_TOKEN` the API is open (log warning) – only acceptable on a trusted LAN. **For remote use put the server behind HTTPS (reverse proxy such as Caddy/nginx) and set a token.**
Tests: `cd server && ../venv/bin/python -m pytest -q`; real inference: `server/scripts/real_inference.py <url> <token_file> <out_dir>`.

## Android
Debug APK: `app/build/outputs/apk/debug/app-debug.apk`. Build (JDK 17+, Android SDK 37, Gradle 9): `gradle :app:assembleDebug` (a Gradle wrapper was not generated; I used the shared toolchain on himtenduh, see `TEST_REPORT.md`). Install with `adb install -r`.
In the app: Settings → address (`192.168.x.y:8765`, or `https://…`) + token → Save & test (or "Find on LAN").
Phone not on the server's network? Tunnel: `ssh -N -L 8765:localhost:8765 user@server` then `adb reverse tcp:8765 tcp:8765` and use `localhost:8765` (this is how it was tested).
