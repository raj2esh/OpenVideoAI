# Design & UI refinement log

Prototypes: `prototypes/A_cinematic_director.html`, `B_creative_flow.html`, `C_editing_desk.html` (+ `shots/` desktop/mobile renders). Decision: `DESIGN_DECISION.md` → hybrid **"Reel"**.
Native Jetpack Compose (no WebView). Warm darkroom palette + ember accent, serif display / monospace labels, hairlines instead of cards, stage rail, honest indeterminate progress.

| Cycle | Seen on the phone | Fixed |
|---|---|---|
| 1 | Create/Settings/Models/Queue render well. Token field showed the secret in clear. "Loaded on GPU: LLM_QWEN" (adapter key). | Token masked; loaded model shown by model name |
| 2 | Editor: **playhead line invisible** (zero-height under scroll); chunky Material zoom slider; "IMPORT SFX" wrapped as "IMPOR T SFX"; "Add text at playhead" wrapped; duplicate assemble button on empty timeline; long project name overflowed | playhead drawn via `matchParentSize`; slim hairline slider; short button labels; single CTA; ellipsis; shorter auto project names |
| 3 | Export offered only 720p (probe too strict: 1080 not 16-aligned; portrait needs height 1920 > encoder max 1440) | aspect-aware capability check; 480/720/1080/1440 offered for 16:9, 4K not; verified by real 1440p export |
| 4 | Dark theme: status-bar clock/icons invisible, light nav bar; project row metadata clipped | system bars follow app theme; metadata wraps |

Screens reviewed: Create, Storyboard, Queue, Models, Settings, Clips, Audio, Editor, Export (light + dark). Touch interaction was driven by real taps via adb (tabs, chips, fields, split, export buttons).
Remaining visual nits: stage-rail needs a swipe to reach later stages on narrow phones; timeline lane labels use small monospace type.
