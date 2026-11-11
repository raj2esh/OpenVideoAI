import os
from pathlib import Path


def local_snapshot(repo: str, models_dir=None) -> str:
    """Resolve a repo id to its newest local snapshot dir (offline; never downloads implicitly).
    Globs instead of huggingface_hub.snapshot_download so deliberately partial downloads (e.g. fp16-only SDXL) are accepted."""
    root = Path(models_dir) / "hub" if models_dir else (Path(os.environ["HF_HOME"]) / "hub" if os.environ.get("HF_HOME") else Path.home() / ".cache/huggingface/hub")
    snaps = sorted((root / ("models--" + repo.replace("/", "--")) / "snapshots").glob("*"), key=lambda p: p.stat().st_mtime)
    if not snaps: raise FileNotFoundError(f"{repo} is not installed")
    return str(snaps[-1])
