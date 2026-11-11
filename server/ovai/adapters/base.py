"""Adapter interface. One adapter per model family; the app only sees task types + parameter schemas."""
from __future__ import annotations
from abc import ABC, abstractmethod
from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable, Optional


class JobCancelled(Exception):
    pass


class ValidationError(ValueError):
    pass


@dataclass
class RunContext:
    job_id: str
    out_dir: Path
    resolve_upload: Callable[[str], Path]               # upload id -> validated path
    report: Callable[[Optional[float], str], None]      # (progress 0..1 or None, message). None = indeterminate
    is_cancelled: Callable[[], bool]
    model_manager: "object" = None

    def check_cancel(self):
        if self.is_cancelled():
            raise JobCancelled()


@dataclass
class AdapterResult:
    outputs: list[str] = field(default_factory=list)    # file names inside out_dir
    data: dict = field(default_factory=dict)            # structured result (script JSON, etc.)
    info: dict = field(default_factory=dict)            # measurements: seconds, peak VRAM, ...


class Adapter(ABC):
    key: str = ""
    @classmethod
    def available(cls) -> bool:
        """Whether the python deps are importable. Cheap check, no weights loaded."""
        return True
    @abstractmethod
    def task_types(self) -> list[str]: ...
    @abstractmethod
    def validate(self, task: str, params: dict, spec, settings) -> dict:
        """Return normalised params or raise ValidationError."""
    @abstractmethod
    def run(self, task: str, params: dict, spec, ctx: RunContext) -> AdapterResult: ...
    def unload(self) -> None: ...
    def parameter_schema(self, task: str, spec) -> dict:
        return {}
