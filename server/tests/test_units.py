import time, pytest
from pathlib import Path
from ovai import jobs as J
from ovai.config import Settings
from ovai.adapters.base import AdapterResult, JobCancelled
from ovai.composer import Timeline, Clip, build_command, srt, Subtitle, clip_duration
from ovai.schemas import Storyboard, extract_json


def mgr(tmp_path, fn=None):
    s = Settings(data_dir=tmp_path, discovery=False)
    return J.JobManager(s, fn or (lambda j, c: AdapterResult()), lambda u: Path(u)), s


def test_state_machine_rejects_illegal_transitions(tmp_path):
    m, _ = mgr(tmp_path); j = m.submit("p", None, "m", "t", {})
    with pytest.raises(J.InvalidTransition): m.transition(j["id"], J.COMPLETED)
    m.transition(j["id"], J.CANCELLED)
    for new in (J.RUNNING, J.WAITING, J.COMPLETED): 
        with pytest.raises(J.InvalidTransition): m.transition(j["id"], new)


def test_restart_recovery_requeues_then_gives_up(tmp_path):
    m, s = mgr(tmp_path); j = m.submit("p", None, "m", "t", {})
    m.transition(j["id"], J.PREPARING, attempts=1); m.transition(j["id"], J.RUNNING)
    m2 = J.JobManager(s, lambda j, c: AdapterResult(data={"ok": 1}), lambda u: Path(u)); m2.start()   # "restart"
    for _ in range(100):
        if m2.get(j["id"])["status"] == "completed": break
        time.sleep(0.05)
    assert m2.get(j["id"])["status"] == "completed" and m2.get(j["id"])["attempts"] == 2
    m2.shutdown()
    m3 = J.JobManager(s, lambda j, c: AdapterResult(), lambda u: Path(u))       # not started: no worker race
    k = m3.submit("p", None, "m", "t", {}); m3.transition(k["id"], J.PREPARING, attempts=5); m3.transition(k["id"], J.RUNNING)
    m3.recover()
    assert m3.get(k["id"])["status"] == "failed" and "restart" in m3.get(k["id"])["error"]


def test_worker_marks_exception_as_failed_with_error(tmp_path):
    def boom(j, c): raise RuntimeError("kaput")
    m, _ = mgr(tmp_path, boom); m.start(); j = m.submit("p", None, "m", "t", {})
    for _ in range(100):
        if m.get(j["id"])["status"] == "failed": break
        time.sleep(0.05)
    assert "kaput" in m.get(j["id"])["error"]; m.shutdown()


def test_progress_is_clamped_and_none_when_unknown(tmp_path):
    seen = []
    def fn(j, c): c.report(None, "x"); seen.append(m.get(j["id"])["progress"]); c.report(5.0, "y"); seen.append(m.get(j["id"])["progress"]); return AdapterResult()
    m, _ = mgr(tmp_path, fn); m.start(); j = m.submit("p", None, "m", "t", {})
    for _ in range(100):
        if m.get(j["id"])["status"] == "completed": break
        time.sleep(0.05)
    assert seen == [None, 1.0]; m.shutdown()


def tl(**kw): return Timeline(clips=[Clip(source="upload:a"), Clip(source="upload:b", transition="fade", transition_s=0.5)], **kw)


def test_timeline_sizes():
    assert tl().size() == (1280, 720) and tl(aspect="9:16").size() == (720, 1280) and tl(aspect="1:1", height=1080).size() == (1080, 1080)
    assert tl(height=480).size()[1] == 480


def test_timeline_total_duration_with_xfade_and_speed():
    t = Timeline(clips=[Clip(source="upload:a"), Clip(source="upload:b", transition="fade", transition_s=1.0, speed=2.0, trim_start=1.0)])
    cmd, total = build_command(t, lambda s: Path("/x/" + s[7:]), {"upload:a": 5.0, "upload:b": 9.0}, Path("o.mp4"))
    assert total == pytest.approx(5.0 + (9.0 - 1.0) / 2.0 - 1.0)
    fg = cmd[cmd.index("-filter_complex") + 1]
    assert "xfade=transition=fade:duration=1.000:offset=4.000" in fg and "setpts=(PTS-STARTPTS)/2.0" in fg


def test_cut_uses_concat_and_no_audio_means_no_audio_map():
    cmd, total = build_command(Timeline(clips=[Clip(source="upload:a"), Clip(source="upload:b")]), lambda s: Path(s[7:]), {"upload:a": 2, "upload:b": 3}, Path("o.mp4"))
    assert total == 5 and "concat=n=2" in cmd[cmd.index("-filter_complex") + 1] and "aac" not in cmd


def test_clip_trim_validation():
    with pytest.raises(ValueError): Clip(source="upload:a", trim_start=3, trim_end=2)
    with pytest.raises(ValueError): Clip(source="upload:a", crop=[0.6, 0, 0.6, 1])
    assert clip_duration(Clip(source="u", trim_start=1, trim_end=3, speed=2), 10) == 1.0


def test_srt_format():
    assert srt([Subtitle(start=0, end=1.5, text="Hi"), Subtitle(start=3661.25, end=3662, text="x")]).startswith("1\n00:00:00,000 --> 00:00:01,500\nHi\n")
    assert "01:01:01,250" in srt([Subtitle(start=3661.25, end=3662, text="x")])


def test_storyboard_serialization_roundtrip():
    raw = 'Sure!\n```json\n{"title":"T","scenes":[{"scene_id":"s1","title":"a","visual_prompt":"p","duration_s":3}]}\n```'
    sb = Storyboard.model_validate(extract_json(raw)); assert Storyboard.model_validate_json(sb.model_dump_json()) == sb
    assert extract_json('<think>hmm {x}</think>{"a":1}') == {"a": 1}
    with pytest.raises(ValueError): extract_json("no json here")
    with pytest.raises(Exception): Storyboard.model_validate({"title": "t", "scenes": []})


def test_idle_unload_frees_only_when_idle_and_not_busy():
    from ovai.model_manager import ModelManager
    class A:
        unloaded = 0
        def unload(self): A.unloaded += 1
    m = ModelManager(); m.adapters["x"] = A(); m.loaded = "x"
    m.touch(True); m.last_used -= 1000
    assert not m.unload_if_idle(60) and A.unloaded == 0          # busy: never unload mid-job
    m.touch(False)
    assert not m.unload_if_idle(60)                              # just used
    m.last_used -= 1000
    assert m.unload_if_idle(60) and m.loaded is None and A.unloaded == 1
    assert not m.unload_if_idle(60)                              # nothing loaded


def test_smooth_slowmo_adds_minterpolate_only_when_slowed():
    from ovai.composer import Timeline, Clip, build_command
    def fg(c):
        cmd, _ = build_command(Timeline(clips=[c], fps=24), lambda s: Path("x.mp4"), {"upload:a": 5.0}, Path("o.mp4"))
        return cmd[cmd.index("-filter_complex") + 1]
    assert "minterpolate=fps=24:mi_mode=mci" in fg(Clip(source="upload:a", speed=0.5, smooth=True))
    assert "minterpolate" not in fg(Clip(source="upload:a", speed=1.0, smooth=True))      # not slowed
    assert "minterpolate" not in fg(Clip(source="upload:a", speed=0.5))                   # not requested


def test_subtitle_style_is_bold_bottom_center_and_keeps_html_color_tags():
    from ovai.composer import Timeline, Clip, Subtitle, build_command, srt
    cmd, _ = build_command(Timeline(clips=[Clip(source="upload:a")]), lambda s: Path("x.mp4"), {"upload:a": 5.0}, Path("o.mp4"), srt_path=Path("s.srt"))
    fg = cmd[cmd.index("-filter_complex") + 1]
    assert "Bold=1" in fg and "Alignment=2" in fg
    assert '<font color="#FFFF00">Sun</font>' in srt([Subtitle(start=0, end=1, text='The <font color="#FFFF00">Sun</font> is gone')])
