"""Keeps at most one heavy model resident; unloads others first. Handles OOM recovery."""
from __future__ import annotations
import gc, logging, threading, time
log = logging.getLogger("ovai.models")


class ModelManager:
    def __init__(self):
        self.lock = threading.RLock()
        self.adapters: dict[str, object] = {}    # adapter key -> instance
        self.loaded: str | None = None           # adapter key holding VRAM
        self.last_used = time.time()
        self.busy = False

    def get(self, key: str, factory):
        with self.lock:
            if key not in self.adapters:
                self.adapters[key] = factory()
            return self.adapters[key]

    def claim(self, key: str):
        """Call before loading weights for `key`: unload whichever other adapter holds the GPU."""
        with self.lock:
            if self.loaded and self.loaded != key:
                log.info("unloading %s to make room for %s", self.loaded, key)
                self.unload(self.loaded)
            self.loaded = key

    def unload(self, key: str | None = None):
        with self.lock:
            keys = [key] if key else list(self.adapters)
            for k in keys:
                a = self.adapters.get(k)
                if a: a.unload()
                if self.loaded == k: self.loaded = None
        free_cuda()

    def touch(self, busy: bool):
        self.busy = busy; self.last_used = time.time()

    def unload_if_idle(self, idle_s: float) -> bool:
        """Frees VRAM when no job has run for idle_s seconds. Returns True if something was unloaded."""
        with self.lock:
            if self.loaded and not self.busy and time.time() - self.last_used >= idle_s:
                log.info("idle for %.0fs: unloading %s to free GPU memory", idle_s, self.loaded)
                self.unload(); return True
        return False

    def status(self) -> dict:
        return {"loaded": self.loaded}


def free_cuda():
    gc.collect()
    try:
        import torch
        if torch.cuda.is_available():
            torch.cuda.empty_cache(); torch.cuda.ipc_collect()
    except Exception:
        pass


def is_oom(e: BaseException) -> bool:
    return "out of memory" in str(e).lower() or type(e).__name__ == "OutOfMemoryError"
