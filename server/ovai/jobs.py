"""Job manager: SQLite-persisted queue, state machine, cancel/retry, event fan-out, restart recovery."""
from __future__ import annotations
import json, sqlite3, threading, time, uuid, logging, queue, traceback, shutil
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Optional

from .adapters.base import AdapterResult, JobCancelled, RunContext

log = logging.getLogger("ovai.jobs")

WAITING, PREPARING, RUNNING, COMPLETED, FAILED, CANCELLED = "waiting", "preparing", "running", "completed", "failed", "cancelled"
TERMINAL = {COMPLETED, FAILED, CANCELLED}
ALLOWED = {
    WAITING: {PREPARING, CANCELLED},
    PREPARING: {RUNNING, FAILED, CANCELLED, WAITING},
    RUNNING: {COMPLETED, FAILED, CANCELLED, WAITING},   # WAITING only via restart recovery
    COMPLETED: set(), FAILED: set(), CANCELLED: set(),
}


class InvalidTransition(Exception):
    pass


SCHEMA = """CREATE TABLE IF NOT EXISTS jobs(
 id TEXT PRIMARY KEY, project_id TEXT, scene_id TEXT, model_id TEXT, task TEXT, params TEXT,
 created REAL, started REAL, finished REAL, status TEXT, progress REAL, message TEXT,
 outputs TEXT, result TEXT, info TEXT, error TEXT, attempts INTEGER DEFAULT 0, retry_of TEXT)"""
COLS = ["id", "project_id", "scene_id", "model_id", "task", "params", "created", "started", "finished", "status", "progress",
        "message", "outputs", "result", "info", "error", "attempts", "retry_of"]
JSON_COLS = {"params", "outputs", "result", "info"}


class JobManager:
    def __init__(self, settings, run_job: Callable[[dict, RunContext], AdapterResult], resolve_upload: Callable[[str], Path], model_manager=None):
        self.s = settings
        self.run_job = run_job
        self.resolve_upload = resolve_upload
        self.model_manager = model_manager
        self.db = sqlite3.connect(str(settings.data_dir / "jobs.db"), check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        self.lock = threading.RLock()
        self.db.execute(SCHEMA); self.db.commit()
        self.q: "queue.Queue[str]" = queue.Queue()
        self.cancel_flags: set[str] = set()
        self.listeners: list[Callable[[dict], None]] = []
        self.stop = threading.Event()
        self.thread: Optional[threading.Thread] = None
        self.current: Optional[str] = None

    # ---- persistence ----
    def _row(self, r) -> dict:
        d = {c: r[c] for c in COLS}
        for c in JSON_COLS:
            d[c] = json.loads(d[c]) if d[c] else ({} if c != "outputs" else [])
        return d

    def get(self, jid: str) -> Optional[dict]:
        with self.lock:
            r = self.db.execute("SELECT * FROM jobs WHERE id=?", (jid,)).fetchone()
        return self._row(r) if r else None

    def list(self, status: Optional[str] = None, project_id: Optional[str] = None, limit: int = 200) -> list[dict]:
        sql, args = "SELECT * FROM jobs WHERE 1=1", []
        if status: sql += " AND status=?"; args.append(status)
        if project_id: sql += " AND project_id=?"; args.append(project_id)
        sql += " ORDER BY created DESC LIMIT ?"; args.append(limit)
        with self.lock:
            rows = self.db.execute(sql, args).fetchall()
        return [self._with_queue(self._row(r)) for r in rows]

    def _with_queue(self, j: dict) -> dict:
        j["queue_position"] = self.queue_position(j["id"]) if j["status"] == WAITING else None
        return j

    def queue_position(self, jid: str) -> Optional[int]:
        with self.lock:
            ids = [r["id"] for r in self.db.execute("SELECT id FROM jobs WHERE status=? ORDER BY created", (WAITING,))]
        return ids.index(jid) + 1 if jid in ids else None

    def _update(self, jid: str, **kw):
        sets, args = [], []
        for k, v in kw.items():
            sets.append(f"{k}=?"); args.append(json.dumps(v) if k in JSON_COLS else v)
        with self.lock:
            self.db.execute(f"UPDATE jobs SET {', '.join(sets)} WHERE id=?", (*args, jid)); self.db.commit()

    def _emit(self, jid: str):
        j = self.get(jid)
        if j:
            ev = {"type": "job", "job": self._with_queue(j)}
            for l in list(self.listeners):
                try: l(ev)
                except Exception: log.exception("listener failed")

    def transition(self, jid: str, new: str, **kw):
        with self.lock:
            j = self.get(jid)
            if not j: raise KeyError(jid)
            if new not in ALLOWED[j["status"]]:
                raise InvalidTransition(f"{j['status']} -> {new}")
            self._update(jid, status=new, **kw)
        self._emit(jid)

    # ---- API ----
    def submit(self, project_id, scene_id, model_id, task, params, retry_of=None) -> dict:
        jid = uuid.uuid4().hex[:12]
        with self.lock:
            self.db.execute("INSERT INTO jobs(id,project_id,scene_id,model_id,task,params,created,status,progress,message,outputs,attempts,retry_of) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                            (jid, project_id, scene_id, model_id, task, json.dumps(params), time.time(), WAITING, None, "queued", "[]", 0, retry_of))
            self.db.commit()
        self.q.put(jid); self._emit(jid)
        return self.get(jid)

    def cancel(self, jid: str) -> dict:
        with self.lock:
            j = self.get(jid)
            if not j: raise KeyError(jid)
            if j["status"] in TERMINAL:
                raise InvalidTransition(f"already {j['status']}")
            self.cancel_flags.add(jid)
            if j["status"] == WAITING:
                self.transition(jid, CANCELLED, finished=time.time(), message="cancelled before start")
        return self.get(jid)

    def retry(self, jid: str) -> dict:
        j = self.get(jid)
        if not j: raise KeyError(jid)
        if j["status"] not in (FAILED, CANCELLED):
            raise InvalidTransition("only failed or cancelled jobs can be retried")
        return self.submit(j["project_id"], j["scene_id"], j["model_id"], j["task"], j["params"], retry_of=jid)

    def delete(self, jid: str):
        j = self.get(jid)
        if not j: raise KeyError(jid)
        if j["status"] not in TERMINAL:
            raise InvalidTransition("cancel the job first")
        with self.lock:
            self.db.execute("DELETE FROM jobs WHERE id=?", (jid,)); self.db.commit()
        shutil.rmtree(self.s.data_dir / "jobs" / jid, ignore_errors=True)

    def out_dir(self, jid: str) -> Path:
        d = self.s.data_dir / "jobs" / jid; d.mkdir(parents=True, exist_ok=True); return d

    # ---- worker ----
    def recover(self):
        """Jobs left preparing/running by a crash/restart are re-queued (bounded) or failed."""
        with self.lock:
            rows = self.db.execute("SELECT * FROM jobs WHERE status IN (?,?,?) ORDER BY created", (PREPARING, RUNNING, WAITING)).fetchall()
        for r in rows:
            j = self._row(r)
            if j["status"] == WAITING:
                self.q.put(j["id"]); continue
            if j["attempts"] < self.s.max_job_retries_on_restart:
                self.transition(j["id"], WAITING, message="re-queued after server restart", progress=None)
                self.q.put(j["id"])
            else:
                self.transition(j["id"], FAILED, finished=time.time(), error="interrupted by server restart (retry limit reached)")

    def start(self):
        self.recover()
        self.thread = threading.Thread(target=self._loop, name="job-worker", daemon=True); self.thread.start()

    def shutdown(self):
        self.stop.set(); self.q.put("")
        if self.thread: self.thread.join(timeout=5)

    def _loop(self):
        while not self.stop.is_set():
            jid = self.q.get()
            if not jid or self.stop.is_set(): continue
            j = self.get(jid)
            if not j or j["status"] != WAITING: continue
            self._execute(j)

    def _execute(self, j: dict):
        jid = j["id"]; self.current = jid
        try:
            self.transition(jid, PREPARING, started=time.time(), message="preparing", attempts=j["attempts"] + 1)
            def report(p, msg):
                if p is not None: p = max(0.0, min(1.0, float(p)))
                self._update(jid, progress=p, message=msg); self._emit(jid)
            ctx = RunContext(job_id=jid, out_dir=self.out_dir(jid), resolve_upload=self.resolve_upload, report=report,
                             is_cancelled=lambda: jid in self.cancel_flags, model_manager=self.model_manager)
            if jid in self.cancel_flags: raise JobCancelled()
            self.transition(jid, RUNNING, message="running")
            res = self.run_job(j, ctx)
            if jid in self.cancel_flags: raise JobCancelled()
            self.transition(jid, COMPLETED, finished=time.time(), progress=1.0, message="done",
                            outputs=res.outputs, result=res.data, info=res.info)
        except JobCancelled:
            self._finish_safe(jid, CANCELLED, message="cancelled")
        except Exception as e:  # noqa
            log.error("job %s failed: %s", jid, e); log.debug(traceback.format_exc())
            self._finish_safe(jid, FAILED, error=f"{type(e).__name__}: {e}"[:2000], message="failed")
        finally:
            self.cancel_flags.discard(jid); self.current = None

    def _finish_safe(self, jid, status, **kw):
        try:
            self.transition(jid, status, finished=time.time(), **kw)
        except InvalidTransition:
            pass
