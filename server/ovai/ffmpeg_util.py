from __future__ import annotations
import re, shutil, subprocess, functools


@functools.lru_cache(maxsize=1)
def ffmpeg_path() -> str:
    p = shutil.which("ffmpeg")
    if p: return p
    import imageio_ffmpeg
    return imageio_ffmpeg.get_ffmpeg_exe()


@functools.lru_cache(maxsize=1)
def capabilities() -> dict:
    """What this ffmpeg build can really do (never assumed)."""
    exe = ffmpeg_path()
    def run(*a): return subprocess.run([exe, "-hide_banner", *a], capture_output=True, text=True).stdout
    enc, filt = run("-encoders"), run("-filters")
    ver = subprocess.run([exe, "-version"], capture_output=True, text=True).stdout
    cfg = next((l for l in ver.splitlines() if l.startswith("configuration")), "")
    return {"path": exe, "version": ver.splitlines()[0] if ver else "?", "gpl": "--enable-gpl" in cfg,
            "libx264": "libx264" in enc, "aac": " aac " in enc, "subtitles_filter": " subtitles " in filt, "drawtext": " drawtext " in filt,
            "xfade": " xfade " in filt}


def probe_duration(path) -> float:
    r = subprocess.run([ffmpeg_path(), "-hide_banner", "-i", str(path)], capture_output=True, text=True)
    m = re.search(r"Duration:\s*(\d+):(\d+):(\d+(?:\.\d+)?)", r.stderr)
    if not m: raise ValueError(f"cannot read duration of {path}")
    return int(m[1]) * 3600 + int(m[2]) * 60 + float(m[3])


def probe_video(path) -> dict:
    r = subprocess.run([ffmpeg_path(), "-hide_banner", "-i", str(path)], capture_output=True, text=True).stderr
    m = re.search(r"Video:.*?,\s*(\d{2,5})x(\d{2,5})", r)
    f = re.search(r"(\d+(?:\.\d+)?)\s*fps", r)
    return {"duration": probe_duration(path), "width": int(m[1]) if m else None, "height": int(m[2]) if m else None,
            "fps": float(f[1]) if f else None, "has_audio": "Audio:" in r}
