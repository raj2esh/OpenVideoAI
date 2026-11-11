from __future__ import annotations
import asyncio, hmac, json, logging, os, socket, threading, time, uuid
from pathlib import Path
from typing import Optional

from fastapi import Depends, FastAPI, File, HTTPException, Request, UploadFile, WebSocket, WebSocketDisconnect, Header, Query
from fastapi.responses import FileResponse, StreamingResponse
from pydantic import BaseModel, Field, ValidationError as PydErr

from . import __version__, API_VERSION, system
from .config import Settings
from .registry import REGISTRY, MOCK_SPECS, public, installed
from .adapters import ADAPTERS, load_class, adapter_available
from .adapters.base import AdapterResult, RunContext, ValidationError
from .jobs import JobManager, InvalidTransition, TERMINAL
from .model_manager import ModelManager, is_oom, free_cuda
from . import composer, ffmpeg_util

log = logging.getLogger("ovai")
DISCOVERY_PORT = 8766
UPLOAD_KINDS = {"image": {"png", "jpg", "jpeg", "webp"}, "audio": {"wav", "mp3", "ogg", "flac", "m4a"}, "video": {"mp4"}}


def sniff(head: bytes) -> Optional[tuple[str, str]]:
    if head.startswith(b"\x89PNG\r\n\x1a\n"): return "image", "png"
    if head[:3] == b"\xff\xd8\xff": return "image", "jpg"
    if head[:4] == b"RIFF" and head[8:12] == b"WEBP": return "image", "webp"
    if head[:4] == b"RIFF" and head[8:12] == b"WAVE": return "audio", "wav"
    if head[:3] == b"ID3" or head[:2] in (b"\xff\xfb", b"\xff\xf3", b"\xff\xf2"): return "audio", "mp3"
    if head[:4] == b"OggS": return "audio", "ogg"
    if head[:4] == b"fLaC": return "audio", "flac"
    if head[4:8] == b"ftyp": return ("audio", "m4a") if head[8:12] in (b"M4A ", b"M4B ") else ("video", "mp4")
    return None


class SubmitJob(BaseModel):
    task: str
    model_id: str
    project_id: str = "default"
    scene_id: Optional[str] = None
    params: dict = Field(default_factory=dict)


def create_app(settings: Optional[Settings] = None) -> FastAPI:
    s = settings or Settings()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    if s.models_dir: os.environ["HF_HOME"] = str(s.models_dir)
    specs = {m.id: m for m in REGISTRY + (MOCK_SPECS if s.mock else [])}
    mm = ModelManager()
    started = time.time()
    subscribers: list[tuple[asyncio.AbstractEventLoop, asyncio.Queue]] = []

    def uploads_dir() -> Path: return s.data_dir / "uploads"

    def upload_path(uid: str) -> Path:
        if not uid.isalnum(): raise ValidationError("invalid upload id")
        hits = list(uploads_dir().glob(uid + ".*"))
        if not hits: raise ValidationError(f"unknown upload {uid}")
        return hits[0]

    def adapter_for(spec):
        return mm.get(spec.adapter, lambda: load_class(spec.adapter)())

    def resolve_source(src: str) -> Path:
        if src.startswith("upload:"): return upload_path(src[7:])
        if src.startswith("job:"):
            jid, _, fname = src[4:].partition("/")
            j = jobs.get(jid)
            if not j or fname not in j["outputs"]: raise ValidationError(f"unknown job output {src}")
            return s.data_dir / "jobs" / jid / fname
        raise ValidationError("source must be upload:<id> or job:<id>/<file>")

    def run_job(j: dict, ctx: RunContext) -> AdapterResult:
        if j["task"] == "compose": return run_compose(j, ctx)
        spec = specs[j["model_id"]]
        ad = adapter_for(spec)
        mm.touch(True)
        try:
            return ad.run(j["task"], j["params"], spec, ctx)
        except Exception as e:
            if is_oom(e): mm.unload(); free_cuda()
            raise
        finally:
            mm.touch(False)

    def run_compose(j, ctx):
        tl = composer.Timeline.model_validate(j["params"]["timeline"])
        lengths = {}
        for src in [c.source for c in tl.clips] + [a.source for a in tl.audio]:
            lengths[src] = ffmpeg_util.probe_duration(resolve_source(src))
        srt_path = None
        if tl.subtitles:
            if not ffmpeg_util.capabilities()["subtitles_filter"]: raise RuntimeError("this ffmpeg build lacks the subtitles filter")
            srt_path = ctx.out_dir / "subs.srt"; srt_path.write_text(composer.srt(tl.subtitles), encoding="utf-8")
        out = ctx.out_dir / "final.mp4"
        cmd, total = composer.build_command(tl, resolve_source, lengths, out, srt_path)
        t0 = time.time()
        composer.run(cmd, total, ctx.report, ctx.is_cancelled)
        return AdapterResult(outputs=["final.mp4"], info={"seconds": round(time.time() - t0, 2), "duration_s": round(total, 3), "bytes": out.stat().st_size, "resolution": "x".join(map(str, tl.size()))})

    jobs = JobManager(s, run_job, upload_path, mm)

    def fan_out(ev):
        for loop, q in list(subscribers):
            loop.call_soon_threadsafe(q.put_nowait, ev)
    jobs.listeners.append(fan_out)

    from contextlib import asynccontextmanager

    @asynccontextmanager
    async def lifespan(_app):
        jobs.start()
        stop_idle = threading.Event()
        if s.idle_unload_s > 0:
            def watch():
                while not stop_idle.wait(min(30, max(1, s.idle_unload_s / 4))): mm.unload_if_idle(s.idle_unload_s)
            threading.Thread(target=watch, daemon=True, name="idle-unload").start()
        if s.discovery: threading.Thread(target=discovery_responder, args=(s,), daemon=True).start()
        if not s.token: log.warning("OVAI_TOKEN is not set: API is unauthenticated. Use only on a trusted LAN.")
        yield
        stop_idle.set(); jobs.shutdown()

    app = FastAPI(title="OpenVideo AI server", version=__version__, lifespan=lifespan)
    app.state.settings, app.state.jobs, app.state.mm = s, jobs, mm

    # ---- auth ----
    def token_ok(candidate: Optional[str]) -> bool:
        return (not s.token) or (candidate is not None and hmac.compare_digest(candidate.encode(), s.token.encode()))

    def auth(authorization: Optional[str] = Header(None)):
        tok = authorization[7:] if authorization and authorization.lower().startswith("bearer ") else None
        if not token_ok(tok): raise HTTPException(401, "invalid or missing bearer token", headers={"WWW-Authenticate": "Bearer"})
    A = [Depends(auth)]


    # ---- info ----
    @app.get("/v1/health")
    def health():
        return {"status": "ok", "version": __version__, "api_version": API_VERSION, "uptime_s": round(time.time() - started), "auth_required": bool(s.token), "mock_mode": s.mock}

    @app.get("/v1/capabilities", dependencies=A)
    def caps():
        g = system.gpus(); fc = ffmpeg_util.capabilities()
        return {"api_version": API_VERSION, "version": __version__, "mock_mode": s.mock, "gpus": g, "ram": system.ram(), "disk": system.disk(s.data_dir),
                "loaded_model": mm.status()["loaded"], "current_job": jobs.current,
                "limits": {"max_upload_mb": s.max_upload_mb, "max_frames": s.max_frames, "max_pixels": s.max_pixels, "max_llm_tokens": s.max_llm_tokens},
                "tasks": sorted({t for sp in specs.values() if sp.adapter and adapter_available(sp.adapter) for t in load_class(sp.adapter)().task_types()} | {"compose"}),
                "export": {"container": ["mp4"], "video_codec": ["h264"] if fc["libx264"] else [], "audio_codec": ["aac"] if fc["aac"] else [],
                           "heights": [480, 720, 1080], "fps": [24, 25, 30, 50, 60], "aspects": list(composer.ASPECTS), "subtitles": fc["subtitles_filter"],
                           "transitions": sorted(composer.XFADE) if fc["xfade"] else ["cut"], "ffmpeg": {k: fc[k] for k in ("version", "gpl")}},
                "auth_required": bool(s.token)}

    @app.get("/v1/models", dependencies=A)
    def models(task_type: Optional[str] = None):
        g = system.gpus()
        out = [public(m, s.models_dir, g, bool(m.adapter) and adapter_available(m.adapter)) for m in specs.values() if not task_type or m.task_type == task_type]
        return {"models": out}

    @app.post("/v1/models/{mid}/unload", dependencies=A)
    def unload(mid: str):
        if mid not in specs: raise HTTPException(404, "unknown model")
        mm.unload(specs[mid].adapter); return {"loaded_model": mm.status()["loaded"]}

    @app.get("/v1/voices", dependencies=A)
    def voices():
        spec = specs.get("kokoro-82m")
        if not spec or not installed(spec, s.models_dir): return {"voices": [], "note": "Kokoro is not installed"}
        from .adapters.tts_kokoro import installed_voices, lang_supported
        from .adapters._hf import local_snapshot
        vs = installed_voices(Path(local_snapshot(spec.repo, s.models_dir)))
        for v in vs: v["supported"] = lang_supported(v["lang_code"])
        return {"voices": vs}

    # ---- uploads ----
    @app.post("/v1/uploads", dependencies=A)
    async def upload(file: UploadFile = File(...)):
        uid = uuid.uuid4().hex[:16]; tmp = uploads_dir() / (uid + ".part"); size = 0; head = b""
        limit = s.max_upload_mb * 1024 * 1024
        try:
            with open(tmp, "wb") as f:
                while chunk := await file.read(1 << 20):
                    if not head: head = chunk[:16]
                    size += len(chunk)
                    if size > limit: raise HTTPException(413, f"file exceeds {s.max_upload_mb} MB limit")
                    f.write(chunk)
            kind = sniff(head)
            if not kind: raise HTTPException(415, "unsupported or unrecognised file type (png/jpg/webp/wav/mp3/ogg/flac/m4a/mp4)")
            if kind[0] == "image":
                from PIL import Image
                try:
                    with Image.open(tmp) as im: im.verify()
                except Exception: raise HTTPException(415, "corrupt image")
            if system.disk(s.data_dir)["free_gb"] < s.min_free_disk_gb: raise HTTPException(507, "server disk is nearly full")
            final = uploads_dir() / f"{uid}.{kind[1]}"; tmp.rename(final)
            return {"upload_id": uid, "kind": kind[0], "ext": kind[1], "bytes": size}
        finally:
            tmp.unlink(missing_ok=True)

    # ---- jobs ----
    @app.post("/v1/jobs", status_code=201, dependencies=A)
    def submit(req: SubmitJob):
        if req.task == "compose":
            try:
                tl = composer.Timeline.model_validate(req.params.get("timeline", {}))
                for src in [c.source for c in tl.clips] + [a.source for a in tl.audio]: resolve_source(src)
            except (PydErr, ValidationError) as e: raise HTTPException(422, str(e))
            req.model_id = "ffmpeg-compose"; params = req.params
        else:
            spec = specs.get(req.model_id)
            if not spec: raise HTTPException(404, f"unknown model {req.model_id}")
            if not spec.adapter or not adapter_available(spec.adapter): raise HTTPException(409, f"no usable adapter for {spec.id}")
            if not installed(spec, s.models_dir): raise HTTPException(409, f"model {spec.id} is not installed on this server")
            if spec.task_type == "video" and req.task not in spec.modes: raise HTTPException(422, f"{spec.id} does not support {req.task}")
            ad = adapter_for(spec)
            if req.task not in ad.task_types(): raise HTTPException(422, f"adapter does not support task {req.task}")
            try:
                params = ad.validate(req.task, req.params, spec, s)
                for k in ("image_upload_id",):
                    if params.get(k): upload_path(params[k])
            except ValidationError as e: raise HTTPException(422, str(e))
            if system.disk(s.data_dir)["free_gb"] < s.min_free_disk_gb: raise HTTPException(507, "server disk is nearly full")
        return jobs.submit(req.project_id, req.scene_id, req.model_id, req.task, params)

    @app.get("/v1/jobs", dependencies=A)
    def list_jobs(status: Optional[str] = None, project_id: Optional[str] = None, limit: int = Query(100, le=500)):
        return {"jobs": jobs.list(status, project_id, limit), "current_job": jobs.current}

    def _get(jid):
        j = jobs.get(jid)
        if not j: raise HTTPException(404, "unknown job")
        return jobs._with_queue(j)

    @app.get("/v1/jobs/{jid}", dependencies=A)
    def get_job(jid: str): return _get(jid)

    @app.post("/v1/jobs/{jid}/cancel", dependencies=A)
    def cancel(jid: str):
        try: return jobs.cancel(jid)
        except KeyError: raise HTTPException(404, "unknown job")
        except InvalidTransition as e: raise HTTPException(409, str(e))

    @app.post("/v1/jobs/{jid}/retry", status_code=201, dependencies=A)
    def retry(jid: str):
        try: return jobs.retry(jid)
        except KeyError: raise HTTPException(404, "unknown job")
        except InvalidTransition as e: raise HTTPException(409, str(e))

    @app.delete("/v1/jobs/{jid}", status_code=204, dependencies=A)
    def delete(jid: str):
        try: jobs.delete(jid)
        except KeyError: raise HTTPException(404, "unknown job")
        except InvalidTransition as e: raise HTTPException(409, str(e))

    @app.get("/v1/jobs/{jid}/files/{name}", dependencies=A)
    def get_file(jid: str, name: str):
        j = _get(jid)
        if name not in j["outputs"]: raise HTTPException(404, "no such output")   # allow-list: no path traversal
        return FileResponse(s.data_dir / "jobs" / jid / name)

    @app.delete("/v1/uploads/{uid}", status_code=204, dependencies=A)
    def del_upload(uid: str):
        try: upload_path(uid).unlink()
        except ValidationError: raise HTTPException(404, "unknown upload")

    # ---- live updates ----
    @app.websocket("/v1/ws")
    async def ws(sock: WebSocket):
        # header-only auth: a ?token= query string would end up in access logs
        hdr = sock.headers.get("authorization", "")
        if not token_ok(hdr[7:] if hdr.lower().startswith("bearer ") else None):
            await sock.close(code=4401); return
        await sock.accept()
        q: asyncio.Queue = asyncio.Queue(); sub = (asyncio.get_running_loop(), q); subscribers.append(sub)
        try:
            await sock.send_json({"type": "hello", "api_version": API_VERSION, "current_job": jobs.current})
            while True: await sock.send_json(await q.get())
        except (WebSocketDisconnect, RuntimeError): pass
        finally: subscribers.remove(sub)

    @app.get("/v1/events", dependencies=A)
    async def sse(request: Request):
        q: asyncio.Queue = asyncio.Queue(); sub = (asyncio.get_running_loop(), q); subscribers.append(sub)
        async def gen():
            try:
                yield "event: hello\ndata: {}\n\n"
                while not await request.is_disconnected():
                    try: ev = await asyncio.wait_for(q.get(), 15); yield f"event: job\ndata: {json.dumps(ev)}\n\n"
                    except asyncio.TimeoutError: yield ": keepalive\n\n"
            finally: subscribers.remove(sub)
        return StreamingResponse(gen(), media_type="text/event-stream")

    return app


def discovery_responder(s: Settings):
    """UDP: replies to b'OVAI_DISCOVER' with a small JSON so the Android app can find the server on the LAN."""
    try:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind(("", DISCOVERY_PORT))
    except OSError as e:
        log.warning("LAN discovery disabled: %s", e); return
    while True:
        data, addr = sock.recvfrom(256)
        if data.strip() == b"OVAI_DISCOVER":
            sock.sendto(json.dumps({"service": "openvideoai", "api_version": API_VERSION, "port": s.port, "auth_required": bool(s.token), "name": socket.gethostname()}).encode(), addr)


def main():
    import uvicorn
    s = Settings(); uvicorn.run(create_app(s), host=s.host, port=s.port, log_level="info")
