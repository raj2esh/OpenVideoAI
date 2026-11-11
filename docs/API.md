# Server API (v1)

Base: `http(s)://<host>:8765`. JSON everywhere. **Auth:** if the server has `OVAI_TOKEN`, every endpoint except `GET /v1/health` requires `Authorization: Bearer <token>` (constant-time compare; 401 otherwise).
WebSocket auth is **header-only** (a `?token=` query string would end up in access logs). Interactive docs: `/docs` (FastAPI).

| Method & path | Purpose |
|---|---|
| `GET /v1/health` | status, version, `api_version` (=1), `auth_required`, `mock_mode` (no auth) |
| `GET /v1/capabilities` | **measured** GPUs (index, name, VRAM total/used/free), RAM, disk, loaded model, current job, limits, supported tasks, **export capabilities** (heights, fps, aspects, transitions, subtitles, ffmpeg version/GPL flag) |
| `GET /v1/models[?task_type=]` | registry: name, family, version, task_type, repo, model_card_url, license, license_class, download_size_gb, required_vram_gb (+`vram_measured`), supported_resolutions, modes, runtime, adapter, recommended, mock, notes, **installed**, **compatibility** {status: compatible/incompatible/no_adapter, reason} |
| `POST /v1/models/{id}/unload` | free that adapter's GPU memory |
| `GET /v1/voices` | installed Kokoro voices {id, lang_code, language, gender, supported} |
| `POST /v1/uploads` (multipart `file`) | validated by **magic bytes** (png/jpg/webp/wav/mp3/ogg/flac/m4a/mp4), size-limited → `{upload_id, kind, bytes}`; `DELETE /v1/uploads/{id}` |
| `POST /v1/jobs` | submit `{task, model_id, project_id, scene_id?, params}` → 201 job. Validation errors → **422** with a readable message; unknown model 404; not installed / no adapter 409; disk full 507 |
| `GET /v1/jobs[?status=&project_id=&limit=]`, `GET /v1/jobs/{id}` | job: id, project_id, scene_id, model_id, task, params, created/started/finished, status, **progress (null when unknown)**, message, outputs, result, info (measurements), error, attempts, retry_of, queue_position |
| `POST /v1/jobs/{id}/cancel` · `POST /v1/jobs/{id}/retry` · `DELETE /v1/jobs/{id}` | 409 on illegal state (retry only failed/cancelled; delete only terminal) |
| `GET /v1/jobs/{id}/files/{name}` | download an output (**allow-list of recorded outputs only**; no path access) |
| `WS /v1/ws` · `GET /v1/events` (SSE) | `{"type":"hello"}` then `{"type":"job","job":{…}}` on every state/progress change |
| UDP `8766` `OVAI_DISCOVER` | LAN discovery → `{"service":"openvideoai","api_version":1,"port":8765,"auth_required":…,"name":host}` |

**Job states:** `waiting → preparing → running → completed | failed | cancelled` (also `running → waiting` only via restart recovery). **Progress** is real step progress for image/video, the ffmpeg `-progress` stream for compose, and `null` for LLM/TTS.

## Tasks & parameters
| task | model | params (server validates; bounds are authoritative) |
|---|---|---|
| `script` / `storyboard` | llm (`qwen3-8b`) | `brief{idea,topic,audience,language,duration_s,style,aspect_ratio,platform,voice,instructions,workflow}`, optional `script`, `max_new_tokens`, `temperature`. Result = validated JSON (retry once on invalid JSON). Storyboard scene: `scene_id,title,description,narration,visual_prompt,camera_movement,subject_movement,lighting,environment,duration_s,transition,required_assets` |
| `enhance_prompt` | llm | `prompt` → `{prompt}`; `captions`: `narration` → `{lines}` |
| `t2i` | image | `prompt, negative_prompt, resolution ∈ {1024x1024,1344x768,768x1344,1152x896,896x1152}, steps 5..80, guidance, seed, count 1..4` |
| `t2v` / `i2v` | video (`wan2.2-ti2v-5b`) | `prompt, negative_prompt, resolution ∈ {1280x704,704x1280,832x480,480x832}, num_frames = 4k+1 (5..121), fps = 24 only, steps 10..60, guidance, seed`; i2v also `image_upload_id` |
| `tts` | tts (`kokoro-82m`) | `text ≤ 20000 chars, voice, speed 0.5..2` → `narration.wav` + `{duration_s, segments[], sample_rate}` |
| `compose` | (ffmpeg) | `timeline{aspect ∈ 16:9/9:16/1:1/4:5, height ∈ 480/720/1080, fps ∈ 24/25/30/50/60, crf 14..34, audio_bitrate_k, clips[{source, trim_start, trim_end, speed 0.25..4, transition ∈ cut/fade/dissolve/wipeleft/wiperight/slideup/slidedown/fadeblack, transition_s, rotate, crop[x,y,w,h]}], audio[{source,start,volume,fade_in,fade_out}], subtitles[{start,end,text}]}`; `source` = `upload:<id>` or `job:<id>/<file>` → `final.mp4` |

Adding a model: implement `Adapter` (`server/ovai/adapters/base.py`: `task_types / validate / run / unload`), register it in `adapters/__init__.py`, and add a `ModelSpec` to `registry.py`. The Android app needs no change (it renders whatever `/v1/models` and `/v1/capabilities` report).
