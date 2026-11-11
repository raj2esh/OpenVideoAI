from __future__ import annotations
import importlib

# key -> (module, class). Imported lazily so missing heavy deps never break the server.
ADAPTERS = {
    "llm_qwen": ("ovai.adapters.llm_qwen", "QwenAdapter"),
    "image_sdxl": ("ovai.adapters.image_sdxl", "SdxlAdapter"),
    "video_wan": ("ovai.adapters.video_wan", "WanAdapter"),
    "tts_kokoro": ("ovai.adapters.tts_kokoro", "KokoroAdapter"),
    "mock_llm": ("ovai.adapters.mock", "MockLlm"),
    "mock_image": ("ovai.adapters.mock", "MockImage"),
    "mock_video": ("ovai.adapters.mock", "MockVideo"),
    "mock_tts": ("ovai.adapters.mock", "MockTts"),
}


def load_class(key: str):
    mod, cls = ADAPTERS[key]
    return getattr(importlib.import_module(mod), cls)


def adapter_available(key: str) -> bool:
    try:
        return key in ADAPTERS and load_class(key).available()
    except Exception:
        return False
