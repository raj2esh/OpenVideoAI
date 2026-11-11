"""Hardware inspection. Reports only what can actually be measured."""
from __future__ import annotations
import shutil, subprocess, os
from pathlib import Path


def gpus() -> list[dict]:
    try:
        out = subprocess.run(
            ["nvidia-smi", "--query-gpu=index,name,memory.total,memory.used,memory.free", "--format=csv,noheader,nounits"],
            capture_output=True, text=True, timeout=10, check=True).stdout
    except Exception:
        return []
    res = []
    cv = os.environ.get("CUDA_VISIBLE_DEVICES")          # nvidia-smi ignores it; the server must only report GPUs it can actually use
    allowed = {int(x) for x in cv.split(",") if x.strip().isdigit()} if cv else None
    for line in out.strip().splitlines():
        i, name, tot, used, free = [x.strip() for x in line.split(",")]
        if allowed is not None and int(i) not in allowed: continue
        res.append({"index": int(i), "name": name, "vram_total_mb": int(tot), "vram_used_mb": int(used), "vram_free_mb": int(free)})
    return res


def ram() -> dict:
    try:
        info = {}
        for l in Path("/proc/meminfo").read_text().splitlines():
            k, v = l.split(":")
            info[k] = int(v.split()[0]) // 1024
        return {"total_mb": info["MemTotal"], "available_mb": info["MemAvailable"]}
    except Exception:
        return {"total_mb": None, "available_mb": None}


def disk(path: Path) -> dict:
    u = shutil.disk_usage(path)
    return {"path": str(path), "total_gb": round(u.total / 1e9, 1), "free_gb": round(u.free / 1e9, 1)}


def visible_gpu_indices() -> list[int]:
    cv = os.environ.get("CUDA_VISIBLE_DEVICES")
    all_g = gpus()
    if cv:
        want = [int(x) for x in cv.split(",") if x.strip().isdigit()]
        return [g["index"] for g in all_g if g["index"] in want]
    return [g["index"] for g in all_g]
