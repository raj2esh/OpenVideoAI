"""Production pipeline (long video + Shorts) on the real OpenVideo AI servers. Resumable.
Usage: python make_sun_production.py <stage> <out_dir>   stages: plan | clips | assemble | thumb | all"""
import json, math, re, sys, textwrap, threading, time, queue
from pathlib import Path
import numpy as np, soundfile as sf, httpx
sys.path.insert(0, str(Path(__file__).parent))
from sun_content import LONG, SHORTS, STYLE, NEGATIVE, KEYWORDS

STAGE, OUT = sys.argv[1], Path(sys.argv[2]); OUT.mkdir(parents=True, exist_ok=True)
for d in ("tts", "clips", "audio", "final"): (OUT / d).mkdir(exist_ok=True)
TOK = (Path(__file__).resolve().parents[2] / "secrets" / "ovai_token").read_text().strip()
SERVERS = ["http://localhost:8765", "http://localhost:8775"]
VIDEOS = [LONG] + SHORTS
CLIP_S = 121 / 24
def cli(base): return httpx.Client(base_url=base, headers={"Authorization": "Bearer " + TOK}, timeout=300)
def log(*a): print(time.strftime("%H:%M:%S"), *a, flush=True)

def run_job(c, task, model, params, poll=3):
    r = c.post("/v1/jobs", json={"task": task, "model_id": model, "params": params}); r.raise_for_status(); jid = r.json()["id"]
    while True:
        j = c.get(f"/v1/jobs/{jid}").json()
        if j["status"] == "completed": return j
        if j["status"] in ("failed", "cancelled"): raise RuntimeError(f"{task} {j['status']}: {j['error']}")
        time.sleep(poll)
def fetch(c, j, name, dest): Path(dest).write_bytes(c.get(f"/v1/jobs/{j['id']}/files/{name}").content)

# ------------------------------------------------------------------ plan: TTS per sentence, timings, cues, clip list
def plan():
    c = cli(SERVERS[0]); plans = {}
    for v in VIDEOS:
        t = 0.6; scenes = []; master = []
        for si, sc in enumerate(v["scenes"]):
            sents = []
            if si: t += 0.35
            for ni, text in enumerate(sc["sent"]):
                wav = OUT / "tts" / f"{v['slug']}_{si}_{ni}.wav"
                if not wav.exists():
                    j = run_job(c, "tts", "kokoro-82m", {"text": text, "voice": v["voice"], "speed": v["speed"]}, poll=0.5); fetch(c, j, "narration.wav", wav)
                data, sr = sf.read(wav, dtype="float32"); d = len(data) / sr
                sents.append({"text": text, "start": round(t, 3), "end": round(t + d, 3)}); master.append((t, data)); t += d + 0.22
            scenes.append({"mood": sc["mood"], "sents": sents, "start": sents[0]["start"], "end": sents[-1]["end"], "shots": sc["shots"]})
        # video windows a_j..b_j (fade overlap OV between scenes)
        ov = v["fade"]; a = [0.0] + [s["start"] - 0.3 for s in scenes[1:]]
        for j, s in enumerate(scenes):
            s["a"] = round(a[j], 3); s["b"] = round((a[j + 1] + ov) if j + 1 < len(scenes) else s["end"] + 1.5, 3)
            D = s["b"] - s["a"]; n = max(1, math.ceil(D / 6.5)); s["n"] = n; s["d"] = round(D / n, 3)
        total = scenes[-1]["b"]
        # master narration (24 kHz mono, peak-normalised)
        sr = 24000; buf = np.zeros(int((total + 1) * sr), dtype=np.float32)
        for st, dat in master: i = int(st * sr); buf[i:i + len(dat)] += dat
        buf *= 0.9 / max(1e-6, np.abs(buf).max()); sf.write(OUT / "audio" / f"{v['slug']}_narration.wav", buf, sr, subtype="PCM_16")
        plans[v["slug"]] = {"scenes": scenes, "total": round(total, 2), "aspect": v["aspect"], "res": v["res"], "fade": ov, "max_chars": v["max_chars"]}
        log(v["slug"], f"duration {total:.1f}s", "clips per scene:", [s["n"] for s in scenes], "total clips", sum(s["n"] for s in scenes))
    (OUT / "plan.json").write_text(json.dumps(plans, indent=1))

# ------------------------------------------------------------------ clips: queue over both GPU servers
def clips():
    plans = json.loads((OUT / "plan.json").read_text()); jobs = queue.Queue(); total = 0
    order = (SHORTS + [LONG]) if "shorts_first" in sys.argv else VIDEOS
    for v in order:
        p = plans[v["slug"]]
        for si, s in enumerate(p["scenes"]):
            for k in range(s["n"]):
                f = OUT / "clips" / f"{v['slug']}_{si}_{k}.mp4"
                if f.exists(): continue
                jobs.put({"file": f, "prompt": f"{s['shots'][k % len(s['shots'])]}, {STYLE}", "res": p["res"], "seed": 1000 + 17 * si + k}); total += 1
    log("clips to generate:", total); failed = []
    def worker(base):
        c = cli(base)
        while True:
            try: it = jobs.get_nowait()
            except queue.Empty: return
            for attempt in (1, 2):
                try:
                    t0 = time.time()
                    j = run_job(c, "t2v", "wan2.2-ti2v-5b", {"prompt": it["prompt"], "negative_prompt": NEGATIVE, "resolution": it["res"], "num_frames": 121, "steps": 30, "seed": it["seed"] + attempt}, poll=3)
                    fetch(c, j, j["outputs"][0], it["file"]); log(base[-4:], it["file"].name, f"{time.time()-t0:.0f}s", j["info"].get("peak_vram_gb"), "GB", "offload" if j["info"].get("cpu_offload") else ""); break
                except Exception as e:
                    log("retry/fail", it["file"].name, e)
                    if attempt == 2: failed.append(it["file"].name)
    th = [threading.Thread(target=worker, args=(b,)) for b in SERVERS]; [t.start() for t in th]; [t.join() for t in th]
    log("clips done; failed:", failed)

def salvage():
    """Recover finished jobs whose output was never downloaded (e.g. after a queue restart): match by prompt + seed."""
    plans = json.loads((OUT / "plan.json").read_text()); want = {}
    for v in VIDEOS:
        for si, s in enumerate(plans[v["slug"]]["scenes"]):
            for k in range(s["n"]):
                f = OUT / "clips" / f"{v['slug']}_{si}_{k}.mp4"
                if not f.exists(): want[(f"{s['shots'][k % len(s['shots'])]}, {STYLE}", 1000 + 17 * si + k + 1)] = f
    got = 0
    for base in SERVERS:
        c = cli(base)
        for j in c.get("/v1/jobs?limit=500").json()["jobs"]:
            if j["task"] == "t2v" and j["status"] == "completed":
                f = want.get((j["params"].get("prompt"), j["params"].get("seed")))
                if f and not f.exists(): fetch(c, j, j["outputs"][0], f); got += 1; log("salvaged", f.name)
    log("salvaged", got)

# ------------------------------------------------------------------ audio: synthesised ambient score + SFX with ducking (no copyrighted music)
SR = 48000
MOODS = {  # chord (Hz), harmonics, tremolo Hz, level
 "mystery": ([55, 110, 130.8, 164.8], 4, 0.18, 1.0), "calm": ([146.8, 220, 293.7], 3, 0.1, 0.7), "drama": ([55, 82.4, 110, 164.8], 6, 0.5, 1.1),
 "cold": ([329.6, 493.9, 740, 987.8], 2, 0.3, 0.55), "hope": ([130.8, 164.8, 196, 261.6, 392], 3, 0.12, 0.9), "deep": ([73.4, 110, 174.6, 220], 4, 0.15, 0.9),
 "swell": ([98, 146.8, 246.9, 392, 493.9], 4, 0.08, 1.0)}
def smooth(x, n): k = np.ones(n) / n; return np.convolve(x, k, mode="same")
def synth_score(p, speech):
    N = int((p["total"] + 1) * SR); t = np.arange(N) / SR; L = np.zeros(N, np.float32); R = np.zeros(N, np.float32); sfx = np.zeros(N, np.float32)
    for si, s in enumerate(p["scenes"]):
        chord, H, trem, lvl = MOODS[s["mood"]]; i0, i1 = int(max(0, s["a"] - 1.0) * SR), min(N, int((s["b"] + 1.0) * SR)); tt = t[i0:i1]
        env = np.clip(np.minimum((tt - tt[0]) / 2.0, (tt[-1] - tt) / 2.0), 0, 1) ** 1.5 * lvl
        glide = 1 + (0.5 * (tt - tt[0]) / max(1e-6, tt[-1] - tt[0]) if s["mood"] == "drama" else 0)
        for f in chord:
            for h in range(1, H + 1):
                for ch, det in ((L, 0.997), (R, 1.003)):
                    ch[i0:i1] += (np.sin(2 * np.pi * f * h * det * glide * tt + 0.7 * h) / (h ** 1.4) / len(chord)).astype(np.float32) * env.astype(np.float32) * (1 + 0.25 * np.sin(2 * np.pi * trem * tt)).astype(np.float32)
        if s["mood"] in ("drama", "mystery"):                                   # low pulse
            per = 1.4 if s["mood"] == "drama" else 2.4
            for pt in np.arange(s["a"], s["b"], per):
                i = int(pt * SR); n = min(N - i, int(0.8 * SR)); tn = np.arange(n) / SR; sfx[i:i + n] += (np.sin(2 * np.pi * 48 * tn) * np.exp(-5 * tn) * 0.5).astype(np.float32)
        if s["mood"] == "cold":                                                 # ice cracks
            rng = np.random.default_rng(si)
            for pt in rng.uniform(s["a"] + 2, s["b"] - 2, 7):
                i = int(pt * SR); n = int(0.12 * SR); tn = np.arange(n) / SR; sfx[i:i + n] += (rng.standard_normal(n) * np.exp(-45 * tn) * 0.35).astype(np.float32)
        if si:                                                                  # transition whoosh
            i = int((s["a"] - 0.2) * SR); n = int(1.4 * SR); tn = np.arange(n) / SR; nz = np.random.default_rng(si + 9).standard_normal(n); lp = smooth(nz, 60) * 6
            sfx[i:i + n] += (lp * np.sin(np.pi * tn / 1.4) ** 2 * 0.25).astype(np.float32)
    i = int(0.3 * SR); n = int(2.5 * SR); tn = np.arange(n) / SR                    # opening impact
    sfx[i:i + n] += (np.sin(2 * np.pi * 38 * tn) * np.exp(-2.2 * tn) * 0.9 + np.random.default_rng(1).standard_normal(n) * np.exp(-9 * tn) * 0.25).astype(np.float32)
    music = np.stack([L, R]); music *= 0.30 / max(1e-6, np.abs(music).max())
    duck = 1 - 0.7 * np.clip(smooth(speech[:N].astype(np.float32), int(0.4 * SR)) * 2.5, 0, 1)   # music gain drops 70% under narration
    music *= duck
    if "disappear" in json.dumps([s for s in p["scenes"][1:2]]) and p["scenes"]:  # scene 2: dramatic silence before the blackout
        e = int(p["scenes"][1]["end"] * SR); music[:, e:e + int(1.6 * SR)] *= 0.05
    mix = music + sfx[None, :] * 0.5 * np.maximum(duck, 0.6)[None, :]
    return np.clip(mix, -0.95, 0.95).T.astype(np.float32), music

def cues(p):
    out = []
    for s in p["scenes"]:
        for se in s["sents"]:
            words = se["text"].split(); chunks, cur = [], ""
            for w in words:
                if cur and len(cur) + 1 + len(w) > p["max_chars"] * 2: chunks.append(cur); cur = w
                else: cur = f"{cur} {w}".strip()
            chunks.append(cur); tot = sum(len(x) for x in chunks); t = se["start"]
            for ch in chunks:
                d = (se["end"] - se["start"]) * len(ch) / tot; out.append({"start": round(t, 3), "end": round(t + d, 3), "text": fmt(ch, p["max_chars"])}); t += d
    return out
def fmt(text, width):
    lines = textwrap.wrap(text, width=width)[:2] if len(text) > width else [text]
    def hl(l):
        for kw in sorted(KEYWORDS, key=len, reverse=True): l = re.sub(rf"(?<![\w>])({re.escape(kw)})(?![\w<])", r'<font color="#FFFF00">\1</font>', l, flags=re.I)
        return l
    return "\n".join(hl(l) for l in lines)

def assemble():
    plans = json.loads((OUT / "plan.json").read_text()); c = cli(SERVERS[0]); c.timeout = 3600
    only = SHORTS if "shorts" in sys.argv else (VIDEOS if "all" in sys.argv or len(sys.argv) < 4 else [v for v in VIDEOS if v["slug"] in sys.argv])
    def up(path):
        r = c.post("/v1/uploads", files={"file": (Path(path).name, Path(path).read_bytes(), "application/octet-stream")}); r.raise_for_status(); return r.json()["upload_id"]
    for v in only:
        p = plans[v["slug"]]; slug = v["slug"]; final = OUT / "final" / f"{slug}.mp4"
        if final.exists(): continue
        nar, sr = sf.read(OUT / "audio" / f"{slug}_narration.wav", dtype="float32"); speech = np.zeros(int((p["total"] + 1) * SR), np.float32)
        for s in p["scenes"]:
            for se in s["sents"]: speech[int(se["start"] * SR):int(se["end"] * SR)] = 1
        mix, music = synth_score(p, speech); sf.write(OUT / "audio" / f"{slug}_score.wav", mix, SR, subtype="PCM_16")
        rms = lambda x: float(np.sqrt(np.mean(np.square(x))) + 1e-9)
        sp = speech[:len(music[0])] > 0; log(slug, "RMS during speech: narration", round(rms(np.interp(np.arange(sp.sum()) , np.arange(sp.sum()), nar[:len(sp)][sp[:len(nar)]] if len(nar) >= len(sp) else nar[:sp.sum()])), 4), "music", round(rms(music[0][sp]), 4))
        w, h = map(int, p["res"].split("x")); crop = [0, round((1 - (w / (16 / 9)) / h) / 2, 4), 1, round((w / (16 / 9)) / h, 4)] if p["aspect"] == "16:9" else [round((1 - (h * 9 / 16) / w) / 2, 4), 0, round((h * 9 / 16) / w, 4), 1]
        ids, tl_clips = {}, []
        for si, s in enumerate(p["scenes"]):
            for k in range(s["n"]):
                f = OUT / "clips" / f"{slug}_{si}_{k}.mp4"
                if not f.exists(): raise SystemExit(f"missing clip {f.name}")
                ids[f.name] = ids.get(f.name) or up(f); d = s["d"]; clip = {"source": f"upload:{ids[f.name]}", "crop": crop}
                if d >= CLIP_S - 0.05: clip.update(speed=round(CLIP_S / d, 4), smooth=True)
                else: clip.update(trim_end=round(d, 3))
                if k == 0 and si > 0: clip.update(transition="fade", transition_s=p["fade"])
                tl_clips.append(clip)
        tl = {"aspect": p["aspect"], "height": 1080, "fps": 24, "crf": 18, "audio_bitrate_k": 256, "clips": tl_clips,
              "audio": [{"source": f"upload:{up(OUT / 'audio' / (slug + '_narration.wav'))}", "volume": 1.0}, {"source": f"upload:{up(OUT / 'audio' / (slug + '_score.wav'))}", "volume": 1.0, "fade_out": 2.0}],
              "subtitles": cues(p)}
        (OUT / "audio" / f"{slug}_timeline.json").write_text(json.dumps(tl, indent=1))
        t0 = time.time(); j = run_job(c, "compose", "ffmpeg-compose", {"timeline": tl}, poll=5); fetch(c, j, "final.mp4", final); log(slug, "FINAL", j["info"], f"{time.time()-t0:.0f}s")

def thumb():
    from PIL import Image, ImageDraw, ImageFont
    c = cli(SERVERS[1]); f = OUT / "final" / "thumbnail.png"
    j = run_job(c, "t2i", "sdxl-base-1.0", {"prompt": "planet Earth floating in black space, one half of the planet frozen white and blue with ice, deep darkness, no sun anywhere, dramatic cinematic lighting, photorealistic, high contrast", "negative_prompt": "text, watermark, cartoon", "resolution": "1344x768", "steps": 35, "seed": 77}, poll=2)
    fetch(c, j, j["outputs"][0], OUT / "final" / "_t.png"); im = Image.open(OUT / "final" / "_t.png").convert("RGB"); w, h = im.size; im = im.crop((0, int((h - w * 9 / 16) / 2), w, int((h + w * 9 / 16) / 2))).resize((1920, 1080), Image.LANCZOS)
    d = ImageDraw.Draw(im); font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 150)
    for i, (txt, col) in enumerate((("WHAT IF THE", "white"), ("SUN VANISHED?", "#FFD400"))):
        x, y = 70, 560 + i * 190
        for dx, dy in [(-5, 0), (5, 0), (0, -5), (0, 5), (6, 6)]: d.text((x + dx, y + dy), txt, font=font, fill="black")
        d.text((x, y), txt, font=font, fill=col)
    im.save(f); log("thumbnail", f)

{"plan": plan, "clips": clips, "salvage": salvage, "assemble": assemble, "thumb": thumb}.get(STAGE, lambda: [plan(), clips(), assemble(), thumb()])()
