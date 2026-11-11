"""REAL inference verification. Talks to a running (non-mock) server over HTTP exactly like the Android app does.
Usage: python real_inference.py <base_url> <token_file> <out_dir>
Everything printed/recorded is measured; failures are recorded, never hidden."""
import json, sys, time, traceback
from pathlib import Path
import httpx

base, tokfile, out = sys.argv[1], sys.argv[2], Path(sys.argv[3])
out.mkdir(parents=True, exist_ok=True)
H = {"Authorization": "Bearer " + Path(tokfile).read_text().strip()}
c = httpx.Client(base_url=base, headers=H, timeout=120)
results, ctx = [], {}


def wait(jid, timeout=3600):
    t0 = time.time(); last = None
    while time.time() - t0 < timeout:
        j = c.get(f"/v1/jobs/{jid}").json()
        key = (j["status"], j["message"])
        if key != last: print(f"   [{time.time()-t0:6.1f}s] {j['status']:9} progress={j['progress']} {j['message']}", flush=True); last = key
        if j["status"] in ("completed", "failed", "cancelled"): return j, time.time() - t0
        time.sleep(2)
    raise TimeoutError(jid)


def step(name, model, fn):
    print(f"\n=== {name} ({model})", flush=True)
    rec = {"step": name, "model": model, "ok": False}
    t0 = time.time()
    try:
        rec.update(fn()); rec["ok"] = True
    except Exception as e:
        rec["error"] = f"{type(e).__name__}: {e}"; traceback.print_exc()
    rec["wall_s"] = round(time.time() - t0, 1)
    results.append(rec); (out / "results.json").write_text(json.dumps({"base_url": base, "caps": ctx.get("caps"), "results": results}, indent=2))
    print("   ->", "OK" if rec["ok"] else "FAILED", rec.get("error", ""), flush=True)


def job(task, model, params, **kw):
    r = c.post("/v1/jobs", json={"task": task, "model_id": model, "params": params, **kw}); r.raise_for_status()
    j, dt = wait(r.json()["id"])
    if j["status"] != "completed": raise RuntimeError(f"job {j['status']}: {j['error']}")
    return j


def fetch(j, name, dest):
    r = c.get(f"/v1/jobs/{j['id']}/files/{name}"); r.raise_for_status(); (out / dest).write_bytes(r.content); return len(r.content)


ctx["caps"] = c.get("/v1/capabilities").json()
print("GPUs:", [(g["index"], g["name"], g["vram_free_mb"]) for g in ctx["caps"]["gpus"]])
BRIEF = {"idea": "A 20 second explainer about how ocean tides work", "audience": "teenagers", "language": "English", "duration_s": 20, "style": "Cinematic documentary", "aspect_ratio": "16:9"}


def s_script():
    j = job("script", "qwen3-8b", {"brief": BRIEF, "max_new_tokens": 1500}); d = j["result"]
    assert d["title"] and d["sections"], "script missing title/sections"
    (out / "script.json").write_text(json.dumps(d, indent=2)); ctx["script"] = d
    return {"title": d["title"], "sections": len(d["sections"]), "info": j["info"]}


def s_storyboard():
    j = job("storyboard", "qwen3-8b", {"brief": BRIEF, "script": ctx["script"], "max_new_tokens": 3000}); d = j["result"]
    assert len(d["scenes"]) >= 2
    (out / "storyboard.json").write_text(json.dumps(d, indent=2)); ctx["sb"] = d
    return {"title": d["title"], "scenes": len(d["scenes"]), "scene_keys": sorted(d["scenes"][0].keys()), "info": j["info"]}


def s_image():
    p = ctx["sb"]["scenes"][0]["visual_prompt"]
    j = job("t2i", "sdxl-base-1.0", {"prompt": p, "resolution": "1344x768", "steps": 25, "seed": 1234})
    n = fetch(j, j["outputs"][0], "scene1.png"); ctx["image_prompt"] = p
    return {"prompt": p, "bytes": n, "params": "1344x768 steps=25 seed=1234", "info": j["info"]}


def s_t2v():
    p = ctx["sb"]["scenes"][0]["visual_prompt"]
    j = job("t2v", "wan2.2-ti2v-5b", {"prompt": p, "resolution": "832x480", "num_frames": 49, "steps": 30, "seed": 7})
    n = fetch(j, j["outputs"][0], "clip_t2v.mp4"); ctx["t2v"] = j
    return {"prompt": p, "bytes": n, "params": "832x480 49 frames (2.04s @24fps) steps=30 seed=7", "info": j["info"]}


def s_i2v():
    up = c.post("/v1/uploads", files={"file": ("scene1.png", (out / "scene1.png").read_bytes(), "image/png")}); up.raise_for_status()
    p = ctx["sb"]["scenes"][min(1, len(ctx["sb"]["scenes"]) - 1)]["visual_prompt"]
    j = job("i2v", "wan2.2-ti2v-5b", {"prompt": p + ", gentle camera movement", "resolution": "832x480", "num_frames": 49, "steps": 25, "seed": 11, "image_upload_id": up.json()["upload_id"]})
    n = fetch(j, j["outputs"][0], "clip_i2v.mp4"); ctx["i2v"] = j
    return {"bytes": n, "params": "832x480 49 frames steps=25 seed=11, start image = SDXL output", "info": j["info"]}


def s_tts():
    text = " ".join(s["narration"] for s in ctx["sb"]["scenes"][:2]) or "Tides are caused by the pull of the moon."
    j = job("tts", "kokoro-82m", {"text": text, "voice": "af_heart", "speed": 1.0}); n = fetch(j, "narration.wav", "narration.wav"); ctx["tts"] = j
    return {"chars": len(text), "bytes": n, "audio_s": j["result"]["duration_s"], "info": j["info"]}


def s_compose():
    tl = {"aspect": "16:9", "height": 720, "fps": 30, "crf": 20, "clips": [{"source": f"job:{ctx['t2v']['id']}/{ctx['t2v']['outputs'][0]}", "trim_end": 2.0},
          {"source": f"job:{ctx['i2v']['id']}/{ctx['i2v']['outputs'][0]}", "transition": "fade", "transition_s": 0.5}],
          "audio": [{"source": f"job:{ctx['tts']['id']}/narration.wav", "volume": 1.0, "fade_in": 0.2, "fade_out": 0.5}],
          "subtitles": [{"start": 0.2, "end": 2.0, "text": "How ocean tides work"}, {"start": 2.2, "end": 3.8, "text": "Pulled by the moon"}]}
    j = job("compose", "ffmpeg-compose", {"timeline": tl}); n = fetch(j, "final.mp4", "final.mp4")
    return {"bytes": n, "info": j["info"], "timeline": tl}


step("1 LLM script generation", "qwen3-8b", s_script)
step("2 LLM storyboard generation", "qwen3-8b", s_storyboard)
step("3 Image generation", "sdxl-base-1.0", s_image)
step("4 Text-to-video", "wan2.2-ti2v-5b", s_t2v)
step("5 Image-to-video", "wan2.2-ti2v-5b", s_i2v)
step("6 Speech synthesis", "kokoro-82m", s_tts)
step("7 Final composition / export", "ffmpeg", s_compose)
print("\nSUMMARY:", [(r["step"], "OK" if r["ok"] else "FAIL") for r in results])
