"""Make narrated videos end-to-end on the real server: LLM storyboard -> Kokoro narration -> Wan clips (length fitted to narration) -> ffmpeg compose.
Usage: python make_videos.py <base_url> <token_file> <out_dir>"""
import json, sys, time, math
from pathlib import Path
import httpx

base, tokfile, out = sys.argv[1], sys.argv[2], Path(sys.argv[3]); out.mkdir(parents=True, exist_ok=True)
c = httpx.Client(base_url=base, headers={"Authorization": "Bearer " + Path(tokfile).read_text().strip()}, timeout=120)

VIDEOS = [
 {"slug": "rainbows", "voice": "af_heart", "brief": {"idea": "A short explainer on how rainbows form: sunlight, raindrops, refraction", "audience": "curious kids", "language": "English", "duration_s": 12, "style": "bright cinematic nature documentary", "aspect_ratio": "16:9"}},
 {"slug": "mountain_lake", "voice": "bm_george", "brief": {"idea": "A calm cinematic morning at a mountain lake, from sunrise mist to warm daylight", "audience": "general", "language": "English", "duration_s": 12, "style": "serene cinematic landscape, golden light", "aspect_ratio": "16:9"}},
]

def wait(jid):
    while True:
        j = c.get(f"/v1/jobs/{jid}").json()
        if j["status"] in ("completed", "failed", "cancelled"):
            if j["status"] != "completed": raise RuntimeError(f"{j['task']} {j['status']}: {j['error']}")
            return j
        time.sleep(2)

def run(task, model, params):
    r = c.post("/v1/jobs", json={"task": task, "model_id": model, "params": params}); r.raise_for_status(); return r.json()["id"]

def get(j, name, dest): (out / dest).write_bytes(c.get(f"/v1/jobs/{j['id']}/files/{name}").content)

# 1 storyboards (LLM) -- ask for exactly 3 short scenes
for v in VIDEOS:
    b = dict(v["brief"]); b["instructions"] = "Exactly 3 scenes. Each narration is ONE short sentence of at most 12 words. visual_prompt must describe a single continuous, concrete shot."
    j = wait(run("storyboard", "qwen3-8b", {"brief": b, "max_new_tokens": 2500})); v["sb"] = j["result"]
    v["sb"]["scenes"] = v["sb"]["scenes"][:3]
    (out / f"{v['slug']}_storyboard.json").write_text(json.dumps(v["sb"], indent=2)); print(v["slug"], "storyboard:", v["sb"]["title"], [s["narration"] for s in v["sb"]["scenes"]], flush=True)

# 2 narration per scene
for v in VIDEOS:
    for i, s in enumerate(v["sb"]["scenes"]):
        j = wait(run("tts", "kokoro-82m", {"text": s["narration"], "voice": v["voice"], "speed": 0.95}))
        s["_tts"] = j; s["_dur"] = j["result"]["duration_s"]; get(j, "narration.wav", f"{v['slug']}_s{i+1}.wav")
        print(v["slug"], i + 1, "narration", s["_dur"], "s", flush=True)

# 3 clips sized to narration (+0.6 s lead-out), 4k+1 frames, 24 fps
for v in VIDEOS:
    for i, s in enumerate(v["sb"]["scenes"]):
        frames = min(121, max(49, 4 * math.ceil((24 * (s["_dur"] + 0.6) - 1) / 4) + 1)); s["_frames"] = frames
        prompt = f"{s['visual_prompt']}, {v['brief']['style']}, smooth natural motion"
        t0 = time.time(); j = wait(run("t2v", "wan2.2-ti2v-5b", {"prompt": prompt, "negative_prompt": "text, watermark, logo, distorted, blurry, low quality", "resolution": "832x480", "num_frames": frames, "steps": 30, "seed": 100 + i}))
        s["_clip"] = j; get(j, j["outputs"][0], f"{v['slug']}_s{i+1}.mp4"); print(v["slug"], i + 1, "clip", frames, "frames", round(time.time() - t0), "s", j["info"].get("peak_vram_gb"), "GB", flush=True)

# 4 compose: fade transitions (0.4 s overlap); narration starts at each clip's start; subtitles = narration text
for v in VIDEOS:
    sc = v["sb"]["scenes"]; clips, audio, subs = [], [], []; cur = 0.0
    for i, s in enumerate(sc):
        dur = s["_frames"] / 24; td = 0.4 if i else 0
        start = cur - td if i else 0.0
        clips.append({"source": f"job:{s['_clip']['id']}/{s['_clip']['outputs'][0]}", **({"transition": "fade", "transition_s": td} if i else {})})
        audio.append({"source": f"job:{s['_tts']['id']}/narration.wav", "start": round(start + 0.15, 3), "volume": 1.0, "fade_in": 0.05, "fade_out": 0.2})
        subs.append({"start": round(start + 0.15, 3), "end": round(start + 0.15 + s["_dur"], 3), "text": s["narration"]})
        cur = start + dur
    tl = {"aspect": "16:9", "height": 720, "fps": 24, "crf": 18, "clips": clips, "audio": audio, "subtitles": subs}
    j = wait(run("compose", "ffmpeg-compose", {"timeline": tl})); get(j, "final.mp4", f"{v['slug']}.mp4"); print(v["slug"], "FINAL", j["info"], flush=True)
print("DONE")
