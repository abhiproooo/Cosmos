# PROJECT.md — Cosmos

> Live project board. If it is not checked here, it is not done.
> Spec: [`docs/inkforge-spec.md`](docs/inkforge-spec.md) · Agent contract: [`AGENTS.md`](AGENTS.md)

## What

An Android **vector drawing + frame-by-frame animation** app with a **C++ core**, a **thin Kotlin platform layer**, an **embedded MCP server**, and a **plugin bus**. An agent and a human drive the same document through the same core API.

## Why

- **Single reference: Moho Pro vector drawing** — the working area is a 3D space; layers sit at different Z depths and the camera can push in, pan and orbit. No other app is a UI or behaviour reference from now on.
- **Vector-first**: strokes are points, never pixels, so they stay editable, deformable, and machine-writable.
- **Agent-drivable** over MCP (`stroke.draw`, `frame.add`, `export.*`) as a first-class path, not a bolt-on.
- **Permissive licenses only** — no GPL/LGPL/commercial terms.
- **Low power** — event-driven, idle = 0% CPU, no thermal runaway.

## Locked direction (do not reopen without explicit instruction)

**Moho Pro, vector drawing only, in a 3D working space.** That is the single reference for UI, tools and behaviour. The app is landscape-locked. The artist draws vector strokes on layers that have depth (`z`) and X/Y rotation, viewed through a perspective camera that can orbit. Parallax and fake depth come from layer placement and camera movement — not from bones or Grease Pencil. The agent can issue the same drawing commands through MCP.

Explicitly abandoned: ibis Paint palette layout, FlipaClip chrome, Blender Grease Pencil emulation, any further "which app should we copy" debate.

## Version split (locked)

| Version | Scope | Status |
|---|---|---|
| **V1** | Moho-style **vector drawing in a 3D working space** (layer Z depth + perspective camera + orbit), layers, frames/timeline, onion skin, audio + lipsync, camera, export, MCP, plugins. The agent draws on command through the same core API. | **building now** |
| **V2** | Bones, LBS skinning, IK, smart bones, full rig-driven 2.5D, Blender Grease Pencil compatibility | **out of scope** — not scheduled, not planned, not mentioned in V1 code |

V1 must not foreclose V2, but it must not build any of it either. The only reserved slots are:

- stable `stroke.id` / `point.id` for the life of the document,
- `parentId` on layers (unused),
- a step/switch track type on the timeline (unused in V1, used later for mouth/blink swaps).

## Locked workflow (every feature)

1. **Find the relevant Moho Lua script or manual page** for the feature.
2. **Read it** and write down the behaviour and math (thresholds, modifiers, order of operations). Reference only — no code is copied.
3. **Only then** implement the feature in original C++/Kotlin, using the same behaviour.
4. Verify locally (shaders with `glslangValidator`, native syntax, Kotlin with the stub compiler), then build in CI and stop for approval.

A feature is not "understood" until its reference behaviour is recorded in `docs/inkforge-spec.md`.

## Locked decisions

| # | Decision |
|---|---|
| **L1** | **Strokes are vector.** Polyline + pressure + brush params; the mesh is rebuilt deterministically. Never baked. |
| **L2** | **Cel-based frame-by-frame.** Frames × layers, holds, onion skin. No tween/keyframe engine. |
| **L3** | **Two equal authoring paths.** Touch and MCP call the same core API. |
| **L4** | **No rigging in V1.** No bones, no weights, no IK, no smart bones. |
| **L5** | **MCP is a first-class surface**, not a late add-on. |
| **L6** | **One tool bus.** Core commands, plugins, and MCP all speak the same JSON-RPC. A plugin is a process, not a native ABI. |
| **L7** | **AI drawing is not in the core.** Image generation, propagation, and lipsync alignment ship as plugins over the bus. |
| **L8** | **Retired.** Replaced by L11/L13 — ibis and FlipaClip are no longer references. |
| **L9** | **Production budget**: draft preview of 1 min ≤ 30 s; final 1080p of 1 min ≤ 15 min; export of existing art ≤ 30 s. |
| **L10** | **Vectors all the way down.** Strokes are anchors with stable ids (freehand samples are anchors without handles). The Bezier densifier + ribbon mesh is the only route to geometry; no raster buffer exists in the document. |
| **L12** | **Landscape only.** Cosmos is locked to horizontal orientation because the Moho workflow needs a wide canvas with left tools, right panels and a bottom timeline. |
| **L11** | **Moho-style workspace is the UI target.** Left grouped tool column, centre canvas, right Style + Layers panels, bottom timeline. Landscape only. |
| **L13** | **Single locked direction: Moho Pro vector drawing in 3D space.** No more switching references. No ibis, no FlipaClip, no Blender Grease Pencil. Every new feature is judged against how Moho Pro handles vector art in a 3D working area. |
| **L14** | **3D workspace is in V1.** Layers get `z`, `rotX`, `rotY`; the camera becomes perspective with orbit. This is for parallax and fake depth, not skeleton animation. Bones, weights, IK and smart bones remain banned by L4. |
| **L15** | **Point removal is safe by construction.** `simplifyStroke()` runs only on freehand strokes (handle-less anchors) and only removes a point whose distance to the segment between its neighbours is within tolerance. Pen paths and shaped paths with Bezier handles are **never** simplified. Kept points keep their stable ids; removed ids are never reused. |
| **L17** | **Script-first workflow.** No feature is implemented until its Moho Lua/manual behaviour is read and recorded. Original code only. |
| **L16** | **The agent draws on command.** MCP/tools call the same C++ core API as touch. No separate AI drawing implementation inside the core. |

## Stack

| Concern | Library | License | Status |
|---|---|---|---|
| Window / input | Kotlin `SurfaceView` + JNI | platform | ✅ in use |
| Graphics API | OpenGL ES 3.0 via EGL (NDK) | platform | ✅ Phase 1 |
| 2D renderer | thin GLES3 renderer behind a `Renderer` interface | own code | ✅ Phase 2 (paper + vector ink) |
| Vector ink model | own ribbon mesh builder (`stroke_mesh.cpp`) | own code | ✅ Phase 2 |
| Stroke modeler (raster) | `google/ink` | Apache-2.0 | ⏸ not used — see D8 |
| Editor chrome | retained Kotlin `View` + platform Canvas | platform | ✅ Phase 2 (rebuilt) |
| MCP transport | cpp-httplib | MIT | ⬜ Phase 6 |
| JSON | nlohmann/json | MIT | ⬜ Phase 6 |
| Plugin host | out-of-process JSON-RPC over loopback | own code | ⬜ Phase 6 |

## Architecture

```
Kotlin edge (SurfaceView, front-buffer, input, JNI, chrome)
        │  narrow JNI
C++ core (document · ink · render · anim · mcp · plugin · export)
```

Kotlin exists only at the Android platform edge. All document state, drawing, animation, MCP, and plugins are C++.

---

## Phase map — V1 (live)

Legend: ✅ done · 🚧 in progress · ⏸ awaiting approval · ⬜ not started

| # | Phase | Deliverable | Status | Gate criteria (how *you* verify) |
|---|---|---|---|---|
| 0 | Skeleton & CI | Gradle + NDK + JNI + CI | ✅ PASS | APK builds in CI; `libcosmos.so` loads |
| 1 | Canvas | SurfaceView → EGL → GLES 3.0, 2-finger drag/pinch/rotate | ✅ PASS | Paper on dark desk; 2 fingers drag/pinch/rotate; idle = 0 fps |
| 1b | Editor shell | FlipaClip-style top bar + collapsible drawer | ✅ PASS | Drawer slides; tool gating works; ⌗ re-fits |
| 2 | **Vector ink + real chrome** | `Document`/`Stroke`/`Point`, ribbon mesh, pressure, undo/redo, stroke eraser, lasso select+delete, eyedropper, top bar, size/opacity sliders, 7-slot tool row, ibis palette popup | ⏸ | Draw a 5 s scribble: line follows the pen, tapers with pressure, no gaps; Undo/Redo step through strokes; Eraser removes whole strokes; Lasso selects and deletes; sliders change width/opacity live |
| 2b | **True vector tools + brush library** | anchor/handle `Point`, cubic Bezier densifier, Pen, Edit (node), Rectangle/Ellipse/Line, 15 brush presets with 7 categories, ibis-style floating tool palette + brush sheet | ⏸ | Pen: tap anchors, drag handles, tap first anchor closes, Finish ends open path; Edit: drag anchors/handles; shapes are editable anchors; Brush sheet: pick Dip Pen, thickness/opacity apply live |
| 2c | **Brush feel + closed shapes** | stabilizer (steady hand), linear pressure→width, smooth+simplify on release, per-end taper off by default, auto-close ends, solid fill, tuning sliders/toggles in brush sheet | ⏸ | Draw slowly then fast: line is smooth, not shaky; changing Steady visibly changes lag; Pressure changes thickness with stylus; closed loop fills solid; undo removes close/fill |
| 2d | **Fill tool + Moho workspace** | working bucket Fill tool (tap a closed shape to toggle fill); title strip + tool bar on top, canvas centre, Layers panel right, tool settings above timeline, timeline strip bottom; insets now cover all four sides | PASS | Tap Fill in the tool bar, tap inside a closed shape → it fills; tap again → unfill; paper fits between the panels without hiding under them |
| 2e | **Moho detail pass** | closed ribbon loops (rect/ellipse no longer open), visible anchors + Bezier handles with Points toggle, separate stroke and fill colours with swatch palettes, Add Point tool, landscape layout with left tool column + responsive insets | ⏸ | Rotate to landscape: tools move to a left column, canvas still fits; draw a rectangle → no gap; Points toggle shows/hides anchors; select Fill colour, fill a shape → uses that colour; Add Point taps a curve → new anchor appears |
| 2f | **Locked landscape + Moho toolbar groups** | app locked to landscape; left toolbar grouped Draw/Fill/Workspace; one expandable Freehand button (Pencil/Brush/Marker) and one expandable Shape button (Rectangle/Ellipse/Line); Moho-style tool-options bar above canvas, Style/Layers right, playback + ruler timeline | ⏸ | Device opens landscape only; tap Freehand → Pencil/Brush/Marker flyout; tap Shape → shape flyout; paper fits between all panels |
| 2g | **Closer Moho match + real landscape lock** | runtime orientation lock in `MainActivity`, grouped tool column with Draw/Fill/Workspace labels, Layers search + eye/lock indicators, timeline tabs (Channels/Sequencer/Motion Graph) and onion-skin chips, cream workspace + blue camera border | ⏸ | Device opens landscape only; left column shows group labels; right panel has search field and layer indicators; timeline shows the three tabs |
| 2h | **Moho canvas + Style/Layers panels** | removed the white paper box; cream workspace with thin blue camera frame; right panel rebuilt as Style (Fill/Stroke checkboxes, swatches, Width, Brush) above Layers (search, layer row with eye/lock); tool-options bar uses Auto-fill/Auto-stroke checkboxes and shape shortcuts | ⏸ | Canvas is cream with a blue outline, not a white rectangle; right panel shows Style then Layers, not four big buttons |
| 2i | **Transform / Curvature / Eraser+** | from `AE_TransformPoints`, `MP_Curvature`, `LM_Eraser` and `HS_SplitSegment`: Move/Scale/Rotate points tool, curvature drag tool, eraser that cuts a shape into pieces instead of deleting it | 🚧 | Transform drag scales/rotates a stroke; Curvature drag rounds/sharpens handles; Eraser splits a stroke, undo restores |
| 2j | **3D vector workspace** | layer `z`, `rotX`, `rotY`; perspective camera; orbit navigation; depth-sorted compositing; camera keys reserved | ⏸ | Two shapes on different Z layers shift at different rates when the camera orbits; drawing still produces editable vector points |
| 2j fix | **Rectangle mesh + panel overlap fixes** | square corners for handle-less closed polygons, synthetic anchors at nominal pressure (no 2x thickness), Style/Layers and options-bar spacing rebuilt, left toolbar rows computed from available height | ⏸ | Rectangle edges meet squarely at corners; outline equals the width slider; no overlapping labels in Style, Layers or options bar |
| 2j fix2 | **Script-derived eraser / weld** | LM_Eraser mask-subtraction behaviour, MP_Curvature math documented, AE_TransformPoints weld radius; 12/12 touch-harness behaviours pass | ⏸ | Eraser splits a two-point line correctly; endpoints snap to other strokes |
| 2j fix3 | **Stroke-off path guide** | Stroke checkbox now hides only the rendered outline; the vector path stays visible as a thin grey guide, matching Moho's Style panel | ⏸ | Turn Auto-stroke off, draw → thin grey editable path is still visible; turn it on → coloured ribbon returns |
| 3a | **Animation output** | frame model (add / duplicate / delete / select), 12 fps playback loop, offscreen RGBA render per frame, GIF89a encoder with loop extension, export to Downloads as `cosmos.gif` | ⏸ | Tap `+`/`Dup` to make 2 frames, draw different art on each, tap `GIF` → `cosmos.gif` appears in Downloads and plays both frames |
| 3 | Layers | add/rename/hide/lock/opacity/merge/delete, layer panel, image import, dirty-rect cache | ⬜ | 8 layers, hide one → instant, only that layer recomposites |
| 4 | Frames & timeline | add/duplicate/delete/hold/select/reorder, filmstrip matrix, FPS | ⬜ | 100-frame doc; tap a frame → canvas switches; drag reorders |
| 5 | Onion skin + playback + audio | prev/next onion, tint, opacity, loop playback, scrub, audio import + waveform | ⬜ | Play at 12 fps; 120 frames in 10 s, no skipped frame; waveform matches audio |
| 6 | MCP + plugin bus | JSON-RPC over loopback `127.0.0.1:8765`, tool surface, plugin host + manifest | ⬜ | `adb forward` → agent draws 10 frames → export; drop a plugin folder → new tool appears |
| 7 | Lipsync | mouth chart asset, phoneme track, step-interpolated mouth keys, auto-align | ⬜ | Import a line of dialogue → mouth shapes land on the right frames |
| 8 | Camera + export | keyed pan/zoom/rotate per shot, PNG sequence with alpha, MP4, GIF | ⬜ | Exported PNG is pixel-identical to the canvas; 1 min exports ≤ 30 s |
| 9 | Moho parity + polish | motion/haptics, exact panel spacing, tool icon set, no other app references | ⬜ | UI no longer overlaps; tools behave like the Moho reference; idle = 0 fps |

**Stop gate:** after every phase the agent stops, reports, and waits for your explicit approval.

### Phase log

| Date | Phase | Result | Evidence |
|---|---|---|---|
| 2026-11-29 | 0 | PASS | [run 46231612823](https://github.com/abhiproooo/Cosmos/actions/runs/46231612823) · `cosmos-debug-apk` 790.6 KB |
| 2026-11-29 | 1 | PASS | [run 46232501828](https://github.com/abhiproooo/Cosmos/actions/runs/46232501828) · 807.7 KB |
| 2026-11-29 | 1b | PASS | [run 46233722488](https://github.com/abhiproooo/Cosmos/actions/runs/46233722488) |
| 2026-11-29 | 2 | ⏸ awaiting your check | [run 46255680540](https://github.com/abhiproooo/Cosmos/actions/runs/46255680540) · `cosmos-debug-apk` 1.19 MB · first-try green |
| 2026-11-29 | 2 fix | PASS | Black canvas on device: paper fragment shader used `smoothstep(vec2, float, vec2)`, which GLSL ES 3.00 does not define. `Renderer::init()` failed → `draw()` bailed → black surface while touch still recorded strokes. Fixed to `smoothstep(vec2, vec2, vec2)`; a missing pass now degrades instead of blanking, and the top bar shows `GL error N`. [run 46259022366](https://github.com/abhiproooo/Cosmos/actions/runs/46259022366) · 1.19 MB · green first try. |
| 2026-11-29 | 2b | PASS | True vector anchors/handles, Bezier pen, node editor, vector shapes, 15 brush presets, floating tool palette, brush sheet. [run 46262445467](https://github.com/abhiproooo/Cosmos/actions/runs/46262445467) · 1.22 MB · green first try. |
| 2026-11-29 | 2c | PASS | Stabilizer, linear pressure width, smooth+simplify, per-end taper off, auto-close, solid fill, tuning controls. Moho behaviour notes queued in spec §21. [run 46270238357](https://github.com/abhiproooo/Cosmos/actions/runs/46270238357) · 1.23 MB · green first try. |
| 2026-11-30 | 3a | ⏸ awaiting your check | Frames + playback + GIF export. Build failed once on `char` narrowing in the GIF header; CI annotations exposed the exact line, fixed. [run 46396381601](https://github.com/abhiproooo/Cosmos/actions/runs/46396381601) · 1.35 MB · green. |
| 2026-11-30 | 2j fix3 | ⏸ awaiting your check | Stroke-off keeps editable path visible. [run 46376907156](https://github.com/abhiproooo/Cosmos/actions/runs/46376907156) · 1.27 MB · 13/13 harness · green. |
| 2026-11-30 | 2j fix2 | ⏸ awaiting your check | Eraser/curvature/weld rewritten from the scripts; 12/12 native touch harness. [run 46365575394](https://github.com/abhiproooo/Cosmos/actions/runs/46365575394) · 1.27 MB · green first try. |
| 2026-11-30 | 2j fix | ⏸ awaiting your check | Rectangle diagnosis via local touch harness; mesh + panel fixes. [run 46354840017](https://github.com/abhiproooo/Cosmos/actions/runs/46354840017) · 1.27 MB · green first try. |
| 2026-11-30 | 2j | ⏸ awaiting your check | 3D vector workspace locked from Moho Camera Tools manual + layer transform scripts. [run 46353027982](https://github.com/abhiproooo/Cosmos/actions/runs/46353027982) · 1.27 MB · green first try. |
| 2026-11-29 | 2i | ⏸ awaiting your check | Transform / Curvature / Eraser+ added from the downloaded scripts. [run 46297818072](https://github.com/abhiproooo/Cosmos/actions/runs/46297818072) · 1.27 MB · green first try. |
| 2026-11-29 | 2h | ⏸ awaiting your check | Moho canvas (cream + blue camera frame) and Style/Layers panels. [run 46293623052](https://github.com/abhiproooo/Cosmos/actions/runs/46293623052) · 1.25 MB · green first try. |
| 2026-11-29 | 2g | ⏸ awaiting your check | Runtime landscape lock + finer Moho details. [run 46291548588](https://github.com/abhiproooo/Cosmos/actions/runs/46291548588) · 1.25 MB · green first try. |
| 2026-11-29 | 2f | ⏸ awaiting your check | Landscape lock + grouped Moho toolbar with Freehand/Shape flyouts, tool-options bar, Style/Layers panel, playback+ruler timeline. [run 46290171866](https://github.com/abhiproooo/Cosmos/actions/runs/46290171866) · 1.25 MB · green first try. |
| 2026-11-29 | 2e | ⏸ awaiting your check | Closed ribbon loops, visible anchors/handles, Points toggle, separate stroke/fill colours + swatches, Add Point tool, landscape tool column. [run 46284146081](https://github.com/abhiproooo/Cosmos/actions/runs/46284146081) · 1.25 MB · green first try. |
| 2026-11-29 | 2d | ⏸ awaiting your check | Working Fill tool + full Moho workspace (title, tool bar, right Layers panel, settings, timeline). First build failed on three `return@forEach` labels in `forEachIndexed` lambdas; fixed and verified locally with `kotlinc 2.0.21` against stub Android classes. [run 46280527657](https://github.com/abhiproooo/Cosmos/actions/runs/46280527657) · 1.23 MB · green. |
| 2026-11-29 | 2c fix | PASS | Fill toggle appeared to block drawing (brush sheet stayed open) → toggles now close the sheet. Undo with a pen path in progress deleted the whole drawing → it now removes one anchor per press, like Moho's Add Point; Redo restores it. "Taper" renamed "Point ends". [run 46275596316](https://github.com/abhiproooo/Cosmos/actions/runs/46275596316) · 1.23 MB · green first try. |

### How to watch

1. **This table** — the single source of truth for what is done.
2. **Actions tab** — every push builds: <https://github.com/abhiproooo/Cosmos/actions>
3. **Run page → Artifacts** — `cosmos-debug-apk` is the installable APK.
4. **Run page → Summary** — on failure, the build error is written there publicly.

---

## Tool inventory (must all exist by Phase 9)

Nothing on this list may be silently dropped. `✅` = works today, `⏳` = scheduled, `—` = not planned in V1.

| Group | Tools | Phase |
|---|---|---|
| Navigation | Move/pan, pinch-zoom, rotate, fit-to-screen, double-tap fit | ✅ |
| Ink | Pencil, Brush, Marker (pressure + taper) | ✅ 2 |
| Vector | Pen (anchors + Bezier handles), Edit (move anchors/handles), Finish/discard path | ✅ 2b |
| Vector shapes | Rectangle, Ellipse, Line — editable anchor/handle geometry, not raster | ✅ 2b |
| Closed shapes | Auto-close near ends, solid fill, ready for masks and point-key deformation | ✅ 2c |
| Brush feel | Steady (stabilizer), Pressure amount, Smooth/Snap/Taper/Fill toggles | ✅ 2c |
| Brush library | 15 presets / 7 categories, floating sheet, thickness + opacity | ✅ 2b |
| Correct | Eraser (stroke-level), Undo, Redo | ✅ 2 |
| Select | Lasso select, Delete selection, Deselect | ✅ 2 |
| Colour | Eyedropper, 8-swatch palette | ✅ 2 |
| Later ink | Fill (bucket), Shape, Text | ⏳ 3–4 |
| Layers | Add, rename, hide, lock, opacity, merge, delete | ⏳ 3 |
| Frames | Add, duplicate, delete, hold, select, reorder, FPS | ⏳ 4 |
| Playback | Play/pause, step, scrub, loop, onion skin | ⏳ 5 |
| Audio | Import, waveform, sync, lipsync track | ⏳ 5, 7 |
| Camera | Keyed pan/zoom/rotate/shake per shot | ⏳ 8 |
| Export | PNG sequence (alpha), MP4, GIF | ⏳ 8 |
| Agent | MCP tool surface + plugin host | ⏳ 6 |

---

## Recurring mistakes → permanent guardrails

| # | Mistake | Guardrail now in place |
|---|---|---|
| 1 | `android-actions/setup-android@v3` broke (Node 20 → 24) | Never use unmaintained actions. `ubuntu-latest` ships the SDK + NDK. |
| 2 | Agent could not read CI logs (403 without admin) | `Publish build failure summary` writes errors to `$GITHUB_STEP_SUMMARY`. Public, token-free. |
| 3 | No local Android build possible (aarch64 host, no JDK/NDK) | CI is the only compiler: **small commits, one concern per push**. |
| 4 | Temptation to add several native dependencies at once | **One new native dependency per phase**, only on a green build. |
| 5 | Kotlin `external fun` in a `companion object` renames the JNI symbol | Native methods are **instance** members of the class that uses them. |
| 6 | Editing the whole workflow to fix one step | One change per iteration; a red run must have one suspect. |
| 7 | Guessing whether YAML/CMake is valid | Workflow YAML syntax-checked locally; CMake errors surfaced by the summary step. |
| 8 | Silent scope drift (SDL2/Skia) | Any stack change is written here **and** in the spec decision log, then reported. |
| 9 | Unbounded fix loops burning CI minutes | `AGENTS.md` caps a phase at **8 build iterations**, then stop and report. |
| 10 | A free-running render loop draining battery | Event-driven only: one-shot `Choreographer.postFrameCallback` per invalidation. |
| 11 | **Re-litigating locked decisions** — burned many turns re-deciding V1/V2, bones, tiers | Locked decisions live in the table above. Reopen only on your explicit instruction; otherwise build. |
| 12 | Docs drifting from code | `PROJECT.md` and the spec are updated **in the same commit** as the phase they describe. |
| 13 | A GLSL ES shader that compiles on the desktop but not on the device | Every shader edit is validated locally with `glslangValidator` **before** pushing (`#version 300 es` is inferred from the source). A missing pass now degrades the picture instead of blanking the surface, and the chrome shows `GL error N`. |

---

## Budgets

| Metric | Target | Phase measured |
|---|---|---|
| Active-stroke latency | ≤ 8 ms | 2 |
| Pan/zoom | 60 fps (120 capable) | 1 |
| Idle CPU | ~0% | 1 |
| Undo depth | 64 steps | 2 |
| Draft preview, 1 min | ≤ 30 s | 5 |
| Export, 1 min of existing art | ≤ 30 s | 8 |
| Final render, 1 min incl. plugins | ≤ 15 min | 8 |
| APK (arm64) | ≤ 40 MB | 8 |
| Battery/thermal | regress-gated on reference device | 9 |

## Non-goals (V1)

Bones, rigging, skinning, IK, 2.5D; a tween/keyframe interpolation engine; AI image generation inside the core; pixel-exact clones of ibis/FlipaClip; cloud/social/marketplace.

## Source of truth

Full technical spec: `docs/inkforge-spec.md` — §16 decision log, §18 V1 model, §19 UI spec, §20 production budget.
