"""Backend tests against MOCK adapters (synthetic output). These are NOT real-inference tests."""
import io, json, time, pytest
from ovai.app import sniff
from .conftest import make, wait_for, submit
from fastapi.testclient import TestClient


def test_health_open_and_reports_mock(client):
    j = client.get("/v1/health").json()
    assert j["status"] == "ok" and j["mock_mode"] and j["api_version"] == 1


def test_auth_required_when_token_set(authed, tmp_path):
    assert authed.get("/v1/capabilities").status_code == 200
    with TestClient(make(tmp_path / "x", token="s3cret")) as anon:
        assert anon.get("/v1/health").status_code == 200           # health stays open
        assert anon.get("/v1/models").status_code == 401
        assert anon.get("/v1/models", headers={"Authorization": "Bearer wrong"}).status_code == 401
        assert anon.post("/v1/jobs", json={"task": "t2i", "model_id": "mock-image"}).status_code == 401


def test_websocket_requires_token(tmp_path):
    from starlette.websockets import WebSocketDisconnect
    with TestClient(make(tmp_path, token="s3cret")) as c:
        with pytest.raises(WebSocketDisconnect):
            with c.websocket_connect("/v1/ws"): pass
        with c.websocket_connect("/v1/ws", headers={"Authorization": "Bearer s3cret"}) as ws:
            assert ws.receive_json()["type"] == "hello"


def test_model_registry_fields_and_license_honesty(client):
    ms = {m["id"]: m for m in client.get("/v1/models").json()["models"]}
    for key in ("name", "family", "version", "task_type", "repo", "model_card_url", "license", "download_size_gb", "required_vram_gb",
                "supported_resolutions", "modes", "runtime", "installed", "compatibility"):
        assert key in ms["wan2.2-ti2v-5b"], key
    assert ms["wan2.2-ti2v-5b"]["license_class"] == "open_source"
    assert ms["sdxl-base-1.0"]["license_class"] == "open_weights"      # OpenRAIL++ is not "open source"
    assert ms["ltx-2"]["license_class"] == "community"
    assert ms["musicgen-small"]["license_class"] == "restricted"
    assert ms["ltx-2"]["compatibility"]["status"] == "no_adapter"
    assert ms["mock-video"]["mock"] is True
    assert client.get("/v1/models?task_type=video").json()["models"]


def test_capabilities_do_not_invent_gpu(client):
    c = client.get("/v1/capabilities").json()
    assert isinstance(c["gpus"], list) and "heights" in c["export"] and 1440 not in c["export"]["heights"]
    assert "compose" in c["tasks"]


def test_job_lifecycle_and_progress(client):
    j = submit(client, "t2v", "mock-video", {"prompt": "a boat", "num_frames": 25, "steps": 5}, project_id="p1", scene_id="s1")
    assert j["status"] in ("waiting", "preparing", "running") and j["project_id"] == "p1" and j["scene_id"] == "s1"
    done = wait_for(client, j["id"])
    assert done["status"] == "completed" and done["progress"] == 1.0 and done["outputs"] == ["clip_mock.mp4"]
    assert done["started"] and done["finished"] and done["created"] <= done["started"] <= done["finished"]
    f = client.get(f"/v1/jobs/{j['id']}/files/clip_mock.mp4")
    assert f.status_code == 200 and f.content[4:8] == b"ftyp"


def test_validation_errors_are_422(client):
    r = client.post("/v1/jobs", json={"task": "t2v", "model_id": "mock-video", "params": {"prompt": "x", "num_frames": 24}})
    assert r.status_code == 422 and "4k+1" in r.text
    assert client.post("/v1/jobs", json={"task": "t2v", "model_id": "nope", "params": {}}).status_code == 404
    assert client.post("/v1/jobs", json={"task": "t2v", "model_id": "ltx-2", "params": {"prompt": "x"}}).status_code in (404, 409)
    assert client.post("/v1/jobs", json={"task": "script", "model_id": "mock-llm", "params": {}}).status_code == 422


def test_not_installed_model_rejected(client):
    r = client.post("/v1/jobs", json={"task": "script", "model_id": "qwen3-14b", "params": {"brief": {"idea": "x"}}})
    assert r.status_code in (409, 404)


def test_cancel_running_job(client):
    j = submit(client, "t2v", "mock-video", {"prompt": "a", "num_frames": 25, "steps": 200, "_sleep": 0.05})
    wait_for(client, j["id"], states=("running",))
    assert client.post(f"/v1/jobs/{j['id']}/cancel").status_code == 200
    assert wait_for(client, j["id"])["status"] == "cancelled"
    assert client.post(f"/v1/jobs/{j['id']}/cancel").status_code == 409   # already terminal


def test_cancel_waiting_job_and_queue_position(client):
    a = submit(client, "t2v", "mock-video", {"prompt": "a", "num_frames": 25, "steps": 100, "_sleep": 0.05})
    b = submit(client, "script", "mock-llm", {"brief": {"idea": "x"}})
    c = submit(client, "script", "mock-llm", {"brief": {"idea": "y"}})
    wait_for(client, a["id"], states=("running",))
    assert client.get(f"/v1/jobs/{b['id']}").json()["queue_position"] == 1
    assert client.get(f"/v1/jobs/{c['id']}").json()["queue_position"] == 2
    assert client.post(f"/v1/jobs/{b['id']}/cancel").json()["status"] == "cancelled"
    assert client.get(f"/v1/jobs/{c['id']}").json()["queue_position"] == 1
    client.post(f"/v1/jobs/{a['id']}/cancel"); wait_for(client, c["id"])


def test_retry_only_failed_or_cancelled(client):
    j = submit(client, "script", "mock-llm", {"brief": {"idea": "x"}}); wait_for(client, j["id"])
    assert client.post(f"/v1/jobs/{j['id']}/retry").status_code == 409
    k = submit(client, "t2v", "mock-video", {"prompt": "a", "num_frames": 25, "steps": 100, "_sleep": 0.05})
    wait_for(client, k["id"], states=("running",)); client.post(f"/v1/jobs/{k['id']}/cancel"); wait_for(client, k["id"])
    r = client.post(f"/v1/jobs/{k['id']}/retry"); assert r.status_code == 201 and r.json()["retry_of"] == k["id"]
    client.post(f"/v1/jobs/{r.json()['id']}/cancel")


def test_storyboard_structure(client):
    j = wait_for(client, submit(client, "storyboard", "mock-llm", {"brief": {"idea": "harbour"}})["id"])
    sc = j["result"]["scenes"]
    assert sc and {"scene_id", "visual_prompt", "camera_movement", "duration_s", "transition"} <= sc[0].keys()


def test_job_list_and_delete(client):
    j = submit(client, "script", "mock-llm", {"brief": {"idea": "x"}}, project_id="pz"); wait_for(client, j["id"])
    assert [x["id"] for x in client.get("/v1/jobs?project_id=pz").json()["jobs"]] == [j["id"]]
    assert client.delete(f"/v1/jobs/{j['id']}").status_code == 204
    assert client.get(f"/v1/jobs/{j['id']}").status_code == 404


def test_path_traversal_blocked(client):
    j = submit(client, "t2i", "mock-image", {"prompt": "x"}); wait_for(client, j["id"])
    for bad in ("..%2F..%2Fjobs.db", "jobs.db", "%2E%2E%2F%2E%2E%2Fjobs.db", "%2Fetc%2Fpasswd", "image_0.png%00"):  # bare ".." is normalised away by the HTTP client, never reaches the route
        assert client.get(f"/v1/jobs/{j['id']}/files/{bad}").status_code == 404


def png_bytes():
    from PIL import Image
    b = io.BytesIO(); Image.new("RGB", (8, 8), "red").save(b, "PNG"); return b.getvalue()


def test_upload_validation(client):
    ok = client.post("/v1/uploads", files={"file": ("a.png", png_bytes(), "image/png")})
    assert ok.status_code == 200 and ok.json()["kind"] == "image"
    assert client.post("/v1/uploads", files={"file": ("evil.png", b"#!/bin/sh\nrm -rf /\n", "image/png")}).status_code == 415   # extension/mime ignored
    assert client.post("/v1/uploads", files={"file": ("c.png", png_bytes()[:20], "image/png")}).status_code == 415             # truncated image
    assert client.delete(f"/v1/uploads/{ok.json()['upload_id']}").status_code == 204


def test_upload_size_limit(tmp_path):
    with TestClient(make(tmp_path, max_upload_mb=1)) as c:
        r = c.post("/v1/uploads", files={"file": ("big.wav", b"RIFF\0\0\0\0WAVE" + b"0" * (2 << 20), "audio/wav")})
        assert r.status_code == 413
        assert not list((tmp_path / "data" / "uploads").glob("*.part"))     # temp file cleaned


def test_i2v_needs_valid_upload(client):
    assert client.post("/v1/jobs", json={"task": "i2v", "model_id": "mock-video", "params": {"prompt": "x", "image_upload_id": "../../etc"}}).status_code == 422


def test_sniff():
    assert sniff(b"\x89PNG\r\n\x1a\n" + b"0" * 8)[0] == "image"
    assert sniff(b"\0\0\0 ftypisom0000")[0] == "video"
    assert sniff(b"MZ\x90\x00") is None


def test_websocket_job_updates(client):
    with client.websocket_connect("/v1/ws") as ws:
        assert ws.receive_json()["type"] == "hello"
        j = submit(client, "t2v", "mock-video", {"prompt": "x", "num_frames": 25, "steps": 4})
        seen = set()
        for _ in range(60):
            ev = ws.receive_json()
            if ev["job"]["id"] == j["id"]:
                seen.add(ev["job"]["status"])
                if ev["job"]["status"] == "completed": break
        assert {"preparing", "running", "completed"} <= seen


def test_compose_end_to_end_with_audio_and_transition(client):
    c1 = wait_for(client, submit(client, "t2v", "mock-video", {"prompt": "a", "num_frames": 49, "resolution": "832x480"})["id"])
    c2 = wait_for(client, submit(client, "t2v", "mock-video", {"prompt": "b", "num_frames": 49, "resolution": "480x832"})["id"])
    a = wait_for(client, submit(client, "tts", "mock-tts", {"text": "Hello there, this is narration for the compose test."})["id"])
    tl = {"aspect": "16:9", "height": 480, "fps": 30, "clips": [{"source": f"job:{c1['id']}/clip_mock.mp4", "trim_end": 1.5},
          {"source": f"job:{c2['id']}/clip_mock.mp4", "transition": "fade", "transition_s": 0.5, "speed": 2.0}],
          "audio": [{"source": f"job:{a['id']}/narration.wav", "volume": 0.8, "fade_in": 0.2, "fade_out": 0.3}]}
    done = wait_for(client, submit(client, "compose", "x", {"timeline": tl})["id"], timeout=60)
    assert done["status"] == "completed", done["error"]
    assert done["info"]["resolution"] == "854x480" or done["info"]["resolution"].endswith("x480")
    assert 2.0 < done["info"]["duration_s"] < 3.2 and done["info"]["bytes"] > 5000
    from ovai.ffmpeg_util import probe_video
    v = probe_video(client.app.state.settings.data_dir / "jobs" / done["id"] / "final.mp4")
    assert v["has_audio"] and v["height"] == 480


def test_compose_rejects_bad_timeline(client):
    bad = {"clips": [{"source": "upload:nope"}]}
    assert client.post("/v1/jobs", json={"task": "compose", "model_id": "x", "params": {"timeline": bad}}).status_code == 422
    for tl in ({"clips": [{"source": "job:../x", "transition": "boom"}]}, {"clips": [], "fps": 30}, {"clips": [{"source": "upload:a"}], "height": 2160}):
        assert client.post("/v1/jobs", json={"task": "compose", "model_id": "x", "params": {"timeline": tl}}).status_code == 422
