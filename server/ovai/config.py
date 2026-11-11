"""Server settings, read from environment variables (prefix OVAI_)."""
from __future__ import annotations
import os
from dataclasses import dataclass, field
from pathlib import Path


def _env(name: str, default: str) -> str:
    return os.environ.get("OVAI_" + name, default)


@dataclass
class Settings:
    data_dir: Path = field(default_factory=lambda: Path(_env("DATA_DIR", "./data")).resolve())
    models_dir: Path | None = field(default_factory=lambda: Path(p).resolve() if (p := _env("MODELS_DIR", "")) else None)
    token: str = field(default_factory=lambda: _env("TOKEN", ""))
    mock: bool = field(default_factory=lambda: _env("MOCK", "0") == "1")
    host: str = field(default_factory=lambda: _env("HOST", "0.0.0.0"))
    port: int = field(default_factory=lambda: int(_env("PORT", "8765")))
    max_upload_mb: int = field(default_factory=lambda: int(_env("MAX_UPLOAD_MB", "200")))
    max_frames: int = field(default_factory=lambda: int(_env("MAX_FRAMES", "241")))
    max_pixels: int = field(default_factory=lambda: int(_env("MAX_PIXELS", str(1280 * 720 + 1))))
    max_llm_tokens: int = field(default_factory=lambda: int(_env("MAX_LLM_TOKENS", "4096")))
    min_free_disk_gb: float = field(default_factory=lambda: float(_env("MIN_FREE_DISK_GB", "5")))
    idle_unload_s: int = field(default_factory=lambda: int(_env("IDLE_UNLOAD_S", "300")))   # 0 disables
    discovery: bool = field(default_factory=lambda: _env("DISCOVERY", "1") == "1")
    max_job_retries_on_restart: int = 2

    def __post_init__(self):
        for sub in ("jobs", "uploads"):
            (self.data_dir / sub).mkdir(parents=True, exist_ok=True)
