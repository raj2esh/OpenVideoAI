"""Timeline -> ffmpeg. Pure command builder (unit-testable) + runner with real progress from ffmpeg's -progress stream."""
from __future__ import annotations
import subprocess, re, tempfile
from pathlib import Path
from typing import Callable
from pydantic import BaseModel, Field, model_validator
from .ffmpeg_util import ffmpeg_path, probe_duration, capabilities

XFADE = {"cut", "fade", "dissolve", "wipeleft", "wiperight", "slideup", "slidedown", "fadeblack"}
ASPECTS = {"16:9": (1920, 1080), "9:16": (1080, 1920), "1:1": (1080, 1080), "4:5": (1080, 1350)}


class Clip(BaseModel):
    source: str                          # "upload:<id>" or "job:<jobid>/<file>"
    trim_start: float = 0
    trim_end: float | None = None
    speed: float = Field(1.0, ge=0.25, le=4)
    transition: str = "cut"              # transition INTO this clip from the previous
    transition_s: float = Field(0.5, ge=0.1, le=3)
    rotate: int = 0                      # 0/90/180/270
    crop: list[float] | None = None      # normalised [x,y,w,h]
    smooth: bool = False                 # motion-interpolate when slowed (speed<1) so slow motion doesn't judder

    @model_validator(mode="after")
    def _v(self):
        if self.transition not in XFADE: raise ValueError(f"transition must be one of {sorted(XFADE)}")
        if self.rotate not in (0, 90, 180, 270): raise ValueError("rotate must be 0/90/180/270")
        if self.trim_end is not None and self.trim_end <= self.trim_start: raise ValueError("trim_end must be > trim_start")
        if self.crop and (len(self.crop) != 4 or not all(0 <= c <= 1 for c in self.crop) or self.crop[2] <= 0 or self.crop[3] <= 0
                          or self.crop[0] + self.crop[2] > 1.0001 or self.crop[1] + self.crop[3] > 1.0001): raise ValueError("invalid crop")
        return self


class AudioTrack(BaseModel):
    source: str
    start: float = Field(0, ge=0)
    volume: float = Field(1.0, ge=0, le=4)
    fade_in: float = Field(0, ge=0)
    fade_out: float = Field(0, ge=0)


class Subtitle(BaseModel):
    start: float
    end: float
    text: str


class Timeline(BaseModel):
    aspect: str = "16:9"
    height: int = 720                    # output short/long side preset by height of a 16:9 frame (720/1080/...)
    fps: int = 30
    crf: int = Field(20, ge=14, le=34)
    audio_bitrate_k: int = Field(192, ge=64, le=320)
    clips: list[Clip] = Field(min_length=1)
    audio: list[AudioTrack] = Field(default_factory=list)
    subtitles: list[Subtitle] = Field(default_factory=list)

    @model_validator(mode="after")
    def _v(self):
        if self.aspect not in ASPECTS: raise ValueError(f"aspect must be one of {list(ASPECTS)}")
        if self.fps not in (24, 25, 30, 50, 60): raise ValueError("fps must be 24/25/30/50/60")
        if self.height not in (480, 720, 1080): raise ValueError("height must be 480/720/1080 (larger sizes are not offered by this renderer)")
        return self

    def size(self) -> tuple[int, int]:
        w, h = ASPECTS[self.aspect]
        scale = self.height / min(w, h) if h >= w else self.height / h
        # keep the 16:9 notion for "720p": height of landscape frame; portrait uses same short side
        short = self.height
        if w >= h: ow, oh = round(short * w / h), short
        else: ow, oh = short, round(short * h / w)
        return ow - ow % 2, oh - oh % 2


def clip_duration(c: Clip, src_len: float) -> float:
    end = c.trim_end if c.trim_end is not None else src_len
    return max(0.05, (min(end, src_len) - c.trim_start) / c.speed)


def srt(subs: list[Subtitle]) -> str:
    def ts(t): h, r = divmod(t, 3600); m, s = divmod(r, 60); return f"{int(h):02}:{int(m):02}:{int(s):02},{int(round((s % 1) * 1000)):03}".replace(",1000", ",999")
    return "\n".join(f"{i}\n{ts(s.start)} --> {ts(s.end)}\n{s.text}\n" for i, s in enumerate(subs, 1))


def build_command(tl: Timeline, resolve: Callable[[str], Path], lengths: dict[str, float], out: Path, srt_path: Path | None = None) -> tuple[list[str], float]:
    """Returns (argv, total_duration_s)."""
    W, H = tl.size()
    inputs: list[str] = []
    cmd = [ffmpeg_path(), "-y", "-hide_banner", "-nostats", "-progress", "pipe:1"]
    fg: list[str] = []
    vlabels, durs = [], []
    for i, c in enumerate(tl.clips):
        p = resolve(c.source); cmd += ["-i", str(p)]; inputs.append(c.source)
        d = clip_duration(c, lengths[c.source]); durs.append(d)
        chain = [f"trim=start={c.trim_start}" + (f":end={c.trim_end}" if c.trim_end is not None else ""), f"setpts=(PTS-STARTPTS)/{c.speed}"]
        if c.smooth and c.speed < 1: chain.append(f"minterpolate=fps={tl.fps}:mi_mode=mci:mc_mode=aobmc:vsbmc=1")
        if c.rotate: chain.append({90: "transpose=1", 180: "transpose=1,transpose=1", 270: "transpose=2"}[c.rotate])
        if c.crop: x, y, w, h = c.crop; chain.append(f"crop=iw*{w}:ih*{h}:iw*{x}:ih*{y}")
        chain += [f"fps={tl.fps}", f"scale={W}:{H}:force_original_aspect_ratio=decrease", f"pad={W}:{H}:(ow-iw)/2:(oh-ih)/2:color=black", "setsar=1", "format=yuv420p"]
        fg.append(f"[{i}:v]" + ",".join(chain) + f"[v{i}]"); vlabels.append(f"v{i}")
    cur, cur_len = "v0", durs[0]
    for i in range(1, len(tl.clips)):
        c = tl.clips[i]; nxt = f"x{i}"
        if c.transition == "cut":
            fg.append(f"[{cur}][v{i}]concat=n=2:v=1:a=0[{nxt}]"); cur_len += durs[i]
        else:
            td = min(c.transition_s, cur_len / 2, durs[i] / 2)
            fg.append(f"[{cur}][v{i}]xfade=transition={c.transition}:duration={td:.3f}:offset={cur_len - td:.3f}[{nxt}]"); cur_len += durs[i] - td
        cur = nxt
    total = cur_len
    if srt_path:
        esc = str(srt_path).replace("\\", "/").replace(":", "\\:").replace("'", "\\'")
        fg.append(f"[{cur}]subtitles='{esc}':force_style='FontSize=22,Bold=1,Outline=2,Shadow=0,Alignment=2,MarginV=18'[vout]"); cur = "vout"
    n = len(tl.clips)
    amaps = []
    for j, a in enumerate(tl.audio):
        p = resolve(a.source); cmd += ["-i", str(p)]
        ln = lengths[a.source]; idx = n + j
        chain = [f"adelay={int(a.start*1000)}|{int(a.start*1000)}", f"volume={a.volume}"]
        if a.fade_in: chain.append(f"afade=t=in:st={a.start:.3f}:d={a.fade_in}")
        if a.fade_out: chain.append(f"afade=t=out:st={max(a.start, a.start + ln - a.fade_out):.3f}:d={a.fade_out}")
        fg.append(f"[{idx}:a]aresample=48000,aformat=channel_layouts=stereo," + ",".join(chain) + f"[a{j}]"); amaps.append(f"[a{j}]")
    cmd += ["-filter_complex", ";".join(fg + ([f"{''.join(amaps)}amix=inputs={len(amaps)}:normalize=0:duration=longest,atrim=0:{total:.3f}[aout]"] if amaps else [])), "-map", f"[{cur}]"]
    if amaps: cmd += ["-map", "[aout]", "-c:a", "aac", "-b:a", f"{tl.audio_bitrate_k}k"]
    cmd += ["-c:v", "libx264", "-preset", "medium", "-crf", str(tl.crf), "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-t", f"{total:.3f}", str(out)]
    return cmd, total


def run(cmd: list[str], total: float, report: Callable[[float | None, str], None], is_cancelled: Callable[[], bool]) -> None:
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    err_lines: list[str] = []
    import threading
    threading.Thread(target=lambda: [err_lines.append(l) for l in proc.stderr], daemon=True).start()
    for line in proc.stdout:
        if is_cancelled():
            proc.kill(); proc.wait()
            from .adapters.base import JobCancelled
            raise JobCancelled()
        m = re.match(r"out_time_us=(\d+)", line)
        if m and total > 0:
            report(min(0.99, int(m[1]) / 1e6 / total), "rendering")
    rc = proc.wait()
    if rc != 0: raise RuntimeError("ffmpeg failed: " + "".join(err_lines[-8:]).strip()[-800:])
