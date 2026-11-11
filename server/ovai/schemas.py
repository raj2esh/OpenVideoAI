"""Structured outputs shared with the Android app (storyboard / script)."""
from __future__ import annotations
import json, re
from typing import Optional
from pydantic import BaseModel, Field, field_validator


class Scene(BaseModel):
    scene_id: str
    title: str
    description: str = ""
    narration: str = ""
    visual_prompt: str
    camera_movement: str = "static"
    subject_movement: str = ""
    lighting: str = ""
    environment: str = ""
    duration_s: float = Field(default=4.0, gt=0, le=30)
    transition: str = "cut"
    required_assets: list[str] = Field(default_factory=list)

    @field_validator("required_assets", mode="before")
    @classmethod
    def _assets(cls, v):
        return v or []


class Storyboard(BaseModel):
    title: str
    hook: str = ""
    scenes: list[Scene] = Field(min_length=1)
    call_to_action: Optional[str] = None


class Script(BaseModel):
    title: str
    hook: str = ""
    introduction: str = ""
    sections: list[dict] = Field(default_factory=list)   # {"heading","narration","scene_description"}
    ending: str = ""
    call_to_action: Optional[str] = None


def extract_json(text: str) -> dict:
    """Pull the first JSON object out of model output (handles ```json fences and chatter)."""
    t = re.sub(r"<think>.*?</think>", "", text, flags=re.S).strip()
    m = re.search(r"```(?:json)?\s*(\{.*\})\s*```", t, flags=re.S)
    if m: t = m.group(1)
    else:
        a, b = t.find("{"), t.rfind("}")
        if a < 0 or b <= a: raise ValueError("no JSON object found in model output")
        t = t[a:b + 1]
    return json.loads(t)
