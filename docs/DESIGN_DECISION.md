# Design decision (Phase 2)

Three prototypes in `prototypes/` (rendered with headless Chrome at 1280x720 and 390x800; screenshots in `prototypes/shots/`).

| | Strength | Weakness | Verdict |
|---|---|---|---|
| A Director | Strongest identity (ember-on-black, serif, mono labels); per-scene camera/light/duration controls are self-explanatory | Models one scene only; prototype overflows horizontally at 390px | Use for Create + Storyboard look and feel |
| B Flow | Makes pipeline stages and blocked/ready/running/done states obvious | Vertical node graph wastes a phone screen; no editing | Reduce to a compact **stage rail** |
| C Desk | Only one supporting real editing (split/delete/undo, inspector, two tracks); works on mobile | Visually generic | Use for the Editor layout |

**Chosen: "Reel"** - hybrid. Warm near-black (#0D0C0B), ember accent (#FFB347), serif display + monospace technical labels, scene *strips* instead of cards, a stage rail for pipeline state, and the C layout for the editor. Light theme: warm paper (#F4EFE6), deeper ember (#B35C00).
