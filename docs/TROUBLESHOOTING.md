# Troubleshooting
| Symptom | Cause / fix |
|---|---|
| App: "Cannot reach the server" | server not running, wrong IP/port, phone on another network (use the SSH+`adb reverse` tunnel), firewall (allow TCP 8765, UDP 8766) |
| "Authentication failed: … valid access token" | token mismatch; re-enter in Settings (it is stored encrypted and never shown in logs) |
| "Plain http is only allowed for servers on your local network" | use `https://` for non-private hosts (reverse proxy with TLS) |
| "Incompatible server: API version" | app and server API versions differ; update the older one |
| Job `failed: …out of memory` / very slow I2V | Wan needs ~34 GB. Free other GPU processes, lower resolution/frames, or accept CPU offload (7× slower). Use *Models → Unload from GPU*; check `nvidia-smi` for other users |
| GPU memory stays high when idle | idle unload defaults to 300 s (`OVAI_IDLE_UNLOAD_S`); a stale server process may still hold VRAM (`pgrep -f "python -m ovai"`) |
| Kokoro hangs/fails on first use | missing spaCy model `en_core_web_sm` (see DEPLOYMENT); non-English voices `ja/zh` need extra packages and show as unsupported |
| SDXL: `IncompleteSnapshotError` / `model_index.json` missing | download the `*.json` configs separately (DEPLOYMENT) |
| Export shows only some resolutions | by design: options come from the actual encoder (aspect-dependent). Use *Server (FFmpeg)* for 25/30/50/60 fps |
| Export error on device | message shows Media3's error code; try a lower resolution or the server renderer |
| 422 when generating | read the message: e.g. `num_frames must be 4k+1`, resolution not supported by the model |
| Queue shows "Reconnecting…" | WebSocket dropped; the app retries with backoff and re-syncs jobs when it reconnects |
| Job stuck after server restart | interrupted jobs are re-queued (max 2 times) then marked failed; use Retry |
| `pkill -f` kills your own SSH shell | use `pgrep -f "[v]env/bin/python -m ovai"` (bracket trick) |
