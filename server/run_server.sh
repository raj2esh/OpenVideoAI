#!/bin/bash
# Start the OpenVideo AI server. Usage: ./run_server.sh [gpu_index]   (env: OVAI_TOKEN_FILE, OVAI_PORT, OVAI_MOCK=1)
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export CUDA_VISIBLE_DEVICES="${1:-${CUDA_VISIBLE_DEVICES:-0}}"
export OVAI_DATA_DIR="${OVAI_DATA_DIR:-$ROOT/server_data}"
export OVAI_MODELS_DIR="${OVAI_MODELS_DIR:-$ROOT/models}"
export HF_HOME="$OVAI_MODELS_DIR" HF_HUB_OFFLINE=1
[ -n "$OVAI_TOKEN_FILE" ] && export OVAI_TOKEN="$(cat "$OVAI_TOKEN_FILE")"
cd "$ROOT/server" && exec "$ROOT/venv/bin/python" -m ovai
