# Test report

Date 2026-11-10. **Mock tests and real-inference tests are reported separately; mock tests never count as model verification.**

## 1. Backend unit/API tests — `server/tests` (pytest) — **32 passed**
Run on himtenduh: `cd server && ../venv/bin/python -m pytest -q`. **All use mock adapters** (`OVAI_MOCK`-style test doubles producing synthetic output) except that `compose` runs the **real FFmpeg**.

Covered: health open / auth required (401 for missing/wrong token, WS rejected without header), model registry fields + licence-class honesty (OpenRAIL++ = open_weights, LTX = community, MusicGen = restricted),
capabilities (no invented GPUs; 1440p not offered), job lifecycle & timestamps, validation errors (422), unknown/not-installed model rejection, cancel running + waiting job, queue positions, retry rules,
storyboard structure, job list/delete, **path-traversal attempts**, **upload validation (magic-byte sniffing ignores extension/MIME; truncated image; size limit & temp-file cleanup)**,
WebSocket job updates, compose end-to-end (real ffmpeg: 2 clips w/ different aspect, fade, speed, narration with fades → probed), compose rejection of bad timelines,
job state-machine illegal transitions, **restart recovery (re-queue then give up after retry limit)**, exception→failed with error text, progress clamping / `None` when unknown,
timeline sizing & duration arithmetic vs xfade, SRT formatting, storyboard JSON extraction/serialisation, idle-unload logic.

## 2. Android JVM unit tests — `app/src/test` — **59 passed**
`gradle :app:testDebugUnitTest` (on himtenduh). Includes the API client against **MockWebServer** (bearer header, 401/422 mapping, multipart upload, atomic download, WebSocket events),
server URL policy (LAN http allowed, remote needs https, credentials in URL rejected), project store (persistence across instances, atomic save, corrupt file skipped, path traversal, asset import sanitising),
timeline operations (split incl. speed, trim clamping, move/delete, transitions, undo/redo bounded), fade/dip math, export validation incl. aspect-aware encoder limits, job state machine, serialisation round-trips of server JSON, parameter builders.
Two of these tests found real bugs (frame count rounding; resolution preference) that I fixed.

## 3. Real inference — see `REAL_INFERENCE_REPORT.md`. 7/7 stages passed on run 3; earlier failed runs documented.

## 4. On-device verification (manual/adb-driven, one phone)
Verified: install, server connect/auth, models & queue screens with live data, full generation flow, persistence across app reinstall, timeline render + split, on-device export (720p, 1440p, probed), server render path, light+dark themes, system bars.
Four refinement cycles with screenshots (see `UI_REFINEMENT.md`).

## 5. NOT verified (be careful)
No automated instrumented (androidTest) suite exists. Not exercised on a device: Photo Picker / SAF import buttons, share sheet, trim/speed/rotate/crop/transition/volume/fade controls in the inspector (logic is unit-tested; the on-device *export* of those effects was not),
text-overlay rendering other than subtitles, scene reorder/delete UI, "consent before remote upload" dialog, HTTPS to a real TLS server, WebSocket reconnect after a real network drop, LAN discovery across a real LAN (protocol tested on loopback only),
release (R8-minified) build, other phones/Android versions.
