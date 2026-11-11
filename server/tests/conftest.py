import time, pytest
from fastapi.testclient import TestClient
from ovai.config import Settings
from ovai.app import create_app


def make(tmp_path, token="", **kw):
    s = Settings(data_dir=tmp_path / "data", token=token, mock=True, discovery=False, **kw)
    return create_app(s)


@pytest.fixture
def client(tmp_path):
    with TestClient(make(tmp_path)) as c:
        yield c


@pytest.fixture
def authed(tmp_path):
    with TestClient(make(tmp_path, token="s3cret")) as c:
        c.headers["Authorization"] = "Bearer s3cret"
        yield c


def wait_for(client, jid, states=("completed", "failed", "cancelled"), timeout=30):
    t0 = time.time()
    while time.time() - t0 < timeout:
        j = client.get(f"/v1/jobs/{jid}").json()
        if j["status"] in states: return j
        time.sleep(0.05)
    raise TimeoutError(client.get(f"/v1/jobs/{jid}").json())


def submit(client, task, model, params, **kw):
    r = client.post("/v1/jobs", json={"task": task, "model_id": model, "params": params, **kw})
    assert r.status_code == 201, r.text
    return r.json()
