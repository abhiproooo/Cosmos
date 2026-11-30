# InkForge — Technical Specification (v0.1, plan draft)

> Working name "InkForge" is a placeholder. Nothing here is implemented yet.
> This is a Plan-mode document: it defines *what* to build and *in what order*.

---

## 1. Product definition

An Android drawing + frame-animation app with a **C++ core**, a **thin Kotlin platform layer**, and an **embedded MCP server** so an agent can draw frame by frame.

### Goals
1. **Brush feel/smoothness in the class of ibis Paint** — low latency, pressure/tilt dynamics, stabilization, no dropped points.
2. **Frame tools in the class of FlipaClip** — timeline, frame select/duplicate/hold, onion skin, playback, FPS.
3. **Agent-drivable over MCP** — `frame.add`, `stroke.draw`, `export.*`, etc.
4. **Permissive licenses only** — no GPL/LGPL/commercial terms.
5. **Low power / no thermal runaway** — idle = 0 fps, dirty-rect rendering, no continuous loop.

### Explicit non-goals (honesty)
- **Pixel-exact clone** of ibis Paint or FlipaClip. Parity is *iterative tuning*, not a one-shot deliverable.
- **100% C++.** The Android front-buffer is Kotlin; that is the one allowed exception.
- Cloud sync, social feed, marketplace, AI image generation.

---

## 2. Stack (all permissive)

| Concern | Library | License | Notes |
|---|---|---|---|
| Window / input / touch | SDL2 | zlib | touch, stylus, lifecycle |
| 2D rendering | Skia | BSD-3 | paths, shaders, blend modes, text |
| Stroke modeling | `google/ink` | Apache-2.0 | prediction, smoothing, variable-width mesh |
| Low-latency stroke | `androidx.ink` (Kotlin) | Apache-2.0 | front-buffer active stroke |
| UI | Retained custom (Skia-drawn widgets) | own code | event-driven, no redraw loop |
| MCP transport | cpp-httplib (or uWebSockets) | MIT / Apache-2.0 | WebSocket + JSON-RPC |
| JSON | nlohmann/json | MIT | — |
| Plugins | Lua + sol2 | MIT | optional scripted addons |
| PNG/GIF | libpng, giflib | zlib / MIT | export |
| MP4 | MediaCodec (via JNI) | platform | hardware H.264 |

**Decision:** Skia over Blend2D (quality + platform familiarity). Revisit only if build size/time becomes a blocker.

---

## 3. Architecture

```
+----------------------------------------------------------+
| Kotlin platform layer (thin)                              |
|  - Activity / lifecycle                                   |
|  - SurfaceView + front-buffer active stroke (androidx.ink)|
|  - MotionEvent + historical points + requestUnbufferedDispatch |
|  - JNI bridge                                             |
+---------------------------+------------------------------+
                            | JNI (narrow, versioned)
+---------------------------v------------------------------+
| C++ core                                                  |
|  canvas/     document, layers, frames, compositor         |
|  ink/        google/ink modeler, brush engine, presets    |
|  render/     Skia renderer, dirty-rect scheduler          |
|  anim/       timeline, onion skin, playback               |
|  mcp/        JSON-RPC server, tool registry               |
|  plugin/     dlopen ABI, Lua host                         |
|  export/     PNG / GIF / MP4                              |
+----------------------------------------------------------+
```

**Rule:** Kotlin exists only at the Android platform edge. All drawing, state, MCP, and plugins live in C++.

---

## 4. Repository layout

```
inkforge/
├── CMakeLists.txt
├── cmake/
│   ├── android.cmake
│   └── skia.cmake
├── app/                      # Android app module (Kotlin shell)
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── kotlin/.../MainActivity.kt
│       └── kotlin/.../InkFrontBuffer.kt
├── core/
│   ├── canvas/               # Document, Layer, Frame, Compositor
│   ├── ink/                  # StrokeModeler, Brush, BrushPreset
│   ├── render/               # SkiaRenderer, DirtyRects, Scheduler
│   ├── anim/                 # Timeline, OnionSkin, Playback
│   ├── mcp/                  # Server, JsonRpc, ToolRegistry
│   ├── plugin/               # Loader, Abi, LuaHost
│   ├── export/               # PngExport, GifExport, Mp4Export
│   └── jni/                  # bridge.cpp
├── plugins/                  # sample plugins
│   └── hello_mcp/
├── third_party/              # skia, ink, sdl2, httplib, json, sol2
├── tests/
│   ├── unit/
│   └── golden/
└── .github/workflows/build.yml
```

---

## 5. Rendering pipeline & latency

### 5.1 Two-path rendering
- **Committed canvas:** retained layer stack, composited on change only.
- **Active stroke:** front-buffered by `androidx.ink` while the pen is down; committed into the layer on `ACTION_UP`.

### 5.2 Input fidelity (this is what "nothing skips" means)
- Read **historical points** (`MotionEvent.getHistoricalX/Y/Pressure`) — never just the latest sample.
- Call `requestUnbufferedDispatch()` on pen-down to bypass input batching.
- Consume **pressure, tilt, orientation, and timestamp** per point.
- Never resample down; the Ink modeler smooths, it does not discard.

### 5.3 Latency budget
| Stage | Target |
|---|---|
| Pen sample → front-buffer pixel | ≤ 8 ms |
| Stroke commit (pen-up → canvas) | ≤ 16 ms |
| Pan/zoom frame | ≤ 16 ms @ 60 Hz, ≤ 8 ms @ 120 Hz |
| Idle frame | 0 (no redraw) |

### 5.4 Power
- **Render on demand.** A frame is scheduled only when something invalidates.
- **Dirty-rect compositing.** Only the bounding box of the changed stroke is recomposited.
- **Layer cache.** Cache composited groups; recomposite one layer.
- **Idle sleep.** Render thread parks when no invalidation.
- **Battery validation:** `dumpsys batterystats` + `dumpsys thermalservice` in CI on a real device profile.

---

### 5.5 Event-driven only (no loops)

No free-running render loop, no polling, no `while (true)`.

- Any change posts **one** one-shot `Choreographer.postFrameCallback`.
- The callback draws once, then stops — it does **not** re-post.
- A new invalidation posts another one-shot callback.
- **Playback is the only repeating case:** the frame callback re-posts *only while* `playing == true`, and cancels on pause/stop.
- Idle ⇒ no callbacks armed ⇒ 0% CPU and no GPU work.

### 5.6 Canvas & graphics API

**Short answer: yes — OpenGL ES underneath, but you do not write raw GL for brushes.**

| Layer | Choice |
|---|---|
| View / surface | `SurfaceView` → `ANativeWindow` (NDK) |
| Graphics API | **OpenGL ES 3.0** (fallback 2.0) — not Vulkan in v1 |
| 2D drawing API | **Skia GPU backend** (`GrDirectContext` + `SkSurface` on the EGL FBO) |
| Active stroke | `androidx.ink` front-buffer (Kotlin, platform `HardwareRenderer`) |
| UI | retained custom widgets drawn with the same Skia canvas |
| Fallback | Skia **raster** backend behind a feature flag for low-end devices |

Why GLES 3.0: widest device support, mature Skia integration, low driver variance. Vulkan is a later optimization, not a v1 requirement.

Dirty-rect path: use `EGL_KHR_partial_update` where available; otherwise scissor and redraw the union rect only.

## 6. Brush engine

### 6.1 Model
A brush = ordered list of **stamp passes** over the stroke path.

Parameters (all in the preset JSON):
- `spacing` (fraction of diameter)
- `size`, `opacity`, `flow`
- `tip_texture` (PNG or procedural)
- `jitter` (position/size/angle/opacity)
- `scatter`
- `pressure_curve` (size, opacity, flow — each a curve)
- `tilt_curve`
- `velocity_curve`
- `stabilization` (0–100, lazy-brush weighted average)
- `blend_mode` (normal, multiply, screen, erase)
- `anti_alias` on/off
- `wet` (reserved; not v1)

### 6.2 Feel-parity techniques
1. **Sub-pixel** stroke positions (float, not int).
2. **Variable-width mesh** from `google/ink`.
3. **Prediction** during the stroke; reconcile on commit.
4. **Stabilization** with adjustable strength (ibis-style "stabilizer").
5. **Analytic or MSAA anti-aliasing.**
6. **120/144 Hz** display-rate sync via `Surface.setFrameRate`.
7. **Palm rejection** (stylus-only mode toggle).
8. **No coalescing loss** (historical points, §5.2).

### 6.3 v1 brush set (5 presets)
| Name | Behaviour |
|---|---|
| Pen | hard round, pressure→size |
| Pencil | textured, pressure→opacity |
| Marker | flat, low opacity buildup |
| Airbrush | soft, flow-based |
| Eraser | destination-out |

Presets live in `assets/brushes/*.json` and are user-editable + plugin-provided.

---

## 7. Animation / frame system (FlipaClip-class)

### 7.1 Data model
```
Document
├── fps (default 12)
├── canvas_size
├── layers[]            (shared across frames)
└── frames[]
    ├── id, index, hold (frames held)
    └── cels[]          (layer_id → raster/vector)
```

### 7.2 Tools to implement
- **Add frame** (blank / duplicate previous)
- **Delete frame**, **duplicate frame**, **hold frame** (extend duration)
- **Frame selection**: tap thumbnail, multi-select, drag-reorder
- **Layer panel**: add/rename/hide/lock/opacity/merge/delete
- **Onion skin**: N previous/next, tinted, adjustable opacity
- **Playback**: loop, speed, frame counter, scrub
- **FPS control**
- **Copy/paste frame**
- **Zoom/pan canvas**, fit-to-screen, 100%

### 7.3 Timeline UI
- Horizontal filmstrip with thumbnails.
- Selected frame highlighted; multi-select with long-press.
- Drag handle to reorder; long-press for context menu (duplicate/delete/hold).
- Onion-skin toggle in timeline header.

---

## 8. MCP server

### 8.1 Transport
- **WebSocket** on `127.0.0.1:8765` (persistent, low overhead).
- Reached from host via `adb forward tcp:8765 tcp:8765`.
- JSON-RPC 2.0; MCP methods `initialize`, `tools/list`, `tools/call`.
- Optional binary side-channel for bulk pixel/frame blits.

### 8.2 Tool surface (v1)
| Tool | Params | Notes |
|---|---|---|
| `canvas.info` | — | size, fps, frame count |
| `canvas.resize` | `w,h` | — |
| `frame.add` | `after?, duplicate?` | returns frame id |
| `frame.duplicate` | `index` | — |
| `frame.delete` | `index` | — |
| `frame.select` | `index` | sets active |
| `frame.hold` | `index, count` | — |
| `frame.set_fps` | `fps` | — |
| `layer.add` | `name, after?` | — |
| `layer.set` | `index, opacity?, visible?, locked?, name?` | — |
| `layer.merge_down` | `index` | — |
| `layer.delete` | `index` | — |
| `stroke.draw` | `frame, layer, points[], pressure[], brush, color, size` | batched |
| `stroke.batch` | `ops[]` | many ops, one call |
| `shape.fill` | `frame, layer, path, color` | — |
| `text.add` | `frame, layer, x,y, text, font, size, color` | — |
| `onion.set` | `prev, next, opacity` | — |
| `export.png` | `frame?, path` | sequence or single |
| `export.gif` | `path, fps` | — |
| `export.mp4` | `path, fps` | MediaCodec |
| `playback.control` | `action` | play/pause/stop/seek |

### 8.3 Example
```json
{
  "jsonrpc": "2.0", "id": 7, "method": "tools/call",
  "params": {
    "name": "stroke.draw",
    "arguments": {
      "frame": 3, "layer": 0,
      "brush": "pen", "color": "#101010", "size": 6.0,
      "points": [[120,300],[124,302],[131,306]],
      "pressure": [0.4,0.5,0.6]
    }
  }
}
```

### 8.4 Speed rules
- One call per **stroke**, not per point.
- `stroke.batch` for multi-stroke sequences.
- No polling; server pushes nothing except `tools/list` changes.

---

## 9. Plugin ABI (addons that add their own MCP)

### 9.1 Contract
```c
// core/plugin/ink_plugin.h
#define INK_PLUGIN_ABI 1

typedef struct McpRegistry McpRegistry;
typedef struct AppApi      AppApi;

typedef struct InkPluginDescriptor {
  uint32_t    abi_version;        // == INK_PLUGIN_ABI
  const char* name;
  const char* version;
  void (*register_tools)(McpRegistry* reg, AppApi* app);
  void (*shutdown)(void);
} InkPluginDescriptor;

// every plugin exports this symbol
extern "C" const InkPluginDescriptor* ink_plugin_entry(void);
```

`AppApi` exposes safe operations (add frame, draw stroke, read doc) without giving raw pointers.

`McpRegistry`:
```c
void mcp_register_tool(McpRegistry*, const char* name,
                       const char* description,
                       const char* schema_json,
                       McpHandlerFn handler, void* userdata);
```

### 9.2 Loading
- Scan `filesDir/plugins/*.so`, `dlopen`, check `abi_version`.
- Optional Lua plugins in `filesDir/plugins/*.lua` via sol2.
- **Security:** allowlist by signature/hash; disabled by default; explicit user toggle.

### 9.3 Example plugin
```cpp
static void register_tools(McpRegistry* reg, AppApi* app) {
  mcp_register_tool(reg, "hello.frame",
    "Add a frame and draw a dot", "{}",
    [](const char* args, void* ud) -> const char* {
      AppApi* a = (AppApi*)ud;
      int f = a->frame_add(-1, false);
      a->stroke_draw(f, 0, /*points*/ nullptr, 0, "pen", "#f00", 4.f);
      return "{\"ok\":true}";
    }, app);
}
extern "C" const InkPluginDescriptor*
ink_plugin_entry() {
  static InkPluginDescriptor d{INK_PLUGIN_ABI,"hello","1.0",register_tools,nullptr};
  return &d;
}
```

---

## 10. Performance & power budgets

| Metric | Budget |
|---|---|
| Cold start → canvas ready | ≤ 1.5 s |
| Active-stroke latency | ≤ 8 ms |
| Pan/zoom | 60 fps (120 on capable) |
| Idle CPU | ~0% |
| Idle GPU | 0 draws |
| 10-min draw session battery | measure & regress-gate |
| Peak skin temp (10-min draw) | measure & regress-gate |
| APK size (arm64) | ≤ 40 MB target |

CI runs `dumpsys batterystats` / `dumpsys thermalservice` deltas on a reference device before a release.

---

## 11. Phased delivery (small first)

Each phase ends with a **shippable APK** and explicit acceptance criteria.

**STOP GATE:** after each phase, stop, hand over the APK + test report, and wait for explicit approval before starting the next phase.

### Phase 0 — Skeleton & CI
- CMake + NDK + SDL2 + Skia; empty window; GitHub Actions builds APK.
- **Done:** APK installs, black canvas, idle CPU ≈ 0.

### Phase 1 — Canvas
- Full-screen canvas, pan/zoom, on-demand render, dirty rects.
- **Done:** 60 fps pan; idle 0 fps; no tearing.

### Phase 2 — Ink & brushes v1
- `google/ink` modeler; Kotlin front-buffer active stroke; 5 brushes; pressure.
- **Done:** ≤ 8 ms latency; 120 Hz stroke; **no dropped points** on a 5 s scribble.

### Phase 3 — Layers
- Add/rename/hide/lock/opacity/merge/delete; layer cache.
- **Done:** 8 layers composite at 60 fps; only dirty layer recomposited.

### Phase 4 — Frames & timeline
- Frame add/duplicate/delete/hold/select/reorder; filmstrip UI; FPS.
- **Done:** 100-frame doc; timeline scrub < 16 ms.

### Phase 5 — Onion skin & playback
- Prev/next onion, tint, opacity; loop playback; scrub.
- **Done:** playback at set FPS with no frame skips.

### Phase 6 — Export
- PNG sequence, GIF, MP4 (MediaCodec).
- **Done:** round-trip export matches canvas pixel-for-pixel (PNG).

### Phase 7 — MCP server
- WebSocket JSON-RPC; v1 tool surface; `adb forward` path.
- **Done:** agent can create doc → draw 10 frames → export MP4 end-to-end.

### Phase 8 — Plugin ABI
- `dlopen` loader; `ink_plugin_entry`; sample `hello_mcp`; Lua host.
- **Done:** drop a `.so` in, restart, new MCP tool appears and draws.

### Phase 9 — Parity tuning
- Brush feel against ibis reference; timeline UX against FlipaClip reference.
- **Done:** side-by-side video comparison; no visible latency/skipping.

---

## 12. Parity matrix ("nothing skips")

| Capability | Source of truth | Phase |
|---|---|---|
| Low-latency stroke | ibis Paint | 2 |
| Pressure/tilt | ibis Paint | 2 |
| Stabilizer | ibis Paint | 2 |
| Brush presets | ibis Paint | 2, 9 |
| Layers | both | 3 |
| Frame timeline | FlipaClip | 4 |
| Frame select/duplicate/hold | FlipaClip | 4 |
| Onion skin | FlipaClip | 5 |
| Playback | FlipaClip | 5 |
| Export PNG/GIF/MP4 | both | 6 |
| MCP control | ours | 7 |
| Plugins | ours | 8 |

**Rule:** a phase is not "done" until every row it owns has a passing test in `tests/`.

---

## 13. Risks

| Risk | Mitigation |
|---|---|
| `androidx.ink` instability | pin version; fall back to own EGL front-buffer |
| Front-buffer device quirks | test matrix; feature flag to disable |
| Skia build complexity | vendor prebuilt; cache in CI |
| Retained-UI code cost | small widget toolkit + golden-image tests |
| "ibis feel" is subjective | record reference strokes; tune stabilization/curves |
| MP4 on device | start with GIF; add MediaCodec behind a flag |

---

## 14. Definition of Done (global)

A release candidate ships only when:
1. All phase acceptance tests pass.
2. Golden-image tests pass (no visual regressions).
3. Battery + thermal deltas within budget.
4. MCP end-to-end demo recorded.
5. No GPL/LGPL dependency in the tree (`license-check` CI job).

---

## 16. Decision log (deviations from v0.1)

| # | Phase | Decision | Why | Reversible? |
|---|---|---|---|---|
| D1 | 1 | **SDL2 dropped.** Window and input come from Kotlin `SurfaceView` + `MotionEvent` + JNI. | SDL2 would be a second window/input system for no gain, and one more native dependency to build. | Yes — reintroduce only if desktop targets are added. |
| D2 | 1 | **Skia deferred to Phase 2.** Phase 1 renders through a thin GLES 3.0 `Renderer` interface. | Skia builds are slow and fragile in CI and would block the canvas. Phase 1 needs one textured quad, not a full 2D engine. | Yes — `Renderer` is an interface; Skia becomes a second implementation. |
| D3 | 1 | **Render on the UI thread** via one-shot `Choreographer.postFrameCallback`. | Simplest correct path: EGL context, surface lifecycle, and the callback all live on the UI thread. No render thread, no locking, no loop. | Yes — move to a dedicated thread if UI-thread frame time exceeds budget. |
| D4 | 1 | **Paper is 1080 × 1920** (portrait) with a procedural grid. | Gives a visible, pannable surface for verifying the canvas before brushes exist. | Yes — becomes `canvas.resize` in Phase 7. |
| D5 | 1 | **Dirty-rect compositing deferred to Phase 3.** Phase 1 redraws one quad per invalidation. | There is no layered content yet, so the only dirty rect is the whole screen. Scissor/dirty-rect work starts when layers exist, where it actually saves work. | Yes — the renderer already takes an explicit screen rect; adding a scissor is local. |
| D6 | 1b | **Editor chrome is a retained Kotlin `View` drawn with `android.graphics.Canvas`** (which *is* Skia, via the platform). | Building text/icons/hit-testing in raw GLES this early would cost many blind CI rounds. Android's Canvas is Skia, so this is still "retained custom widgets, Skia-drawn" — just the platform's Skia instead of a vendored one. | Yes — the chrome is one file; the core never sees it. |
| D7 | 1b | **Camera gained rotation.** Two fingers = drag + pinch + rotate, anchored to the paper point under the finger midpoint, with 5° snapping to 0/90/180/270. | Matches the user's gesture model and keeps the paper under the fingers. | No — rotation is a camera property, not a document edit. |
| D8 | 2 | **Own ribbon mesh builder instead of `google/ink`.** `stroke_mesh.cpp` turns a polyline + pressure into a triangle strip; the fragment shader anti-aliases the edge. | `google/ink` is a raster stroke modeler: it exists to paint pixels. V1 stores strokes as vectors and must be able to re-mesh them for deformation, erasing and MCP edits, so a raster modeler is the wrong shape. One dependency avoided. | Yes — `google/ink` can back a raster brush later, behind the same `Stroke` type. |
| D9 | 2 | **Bones/rigging removed from the roadmap entirely.** V1 is drawing + frame-by-frame + MCP + plugins. | The user's target look (hand-drawn line art) is drawn, not rigged. Rigging was consuming planning time and buying nothing for that look. | Yes — the reserved `parentId` and switch-track slots keep the door open. |
| D10 | 2 | **AI drawing is not a core feature.** Image generation, inbetween propagation and lipsync alignment are plugins on the tool bus. | Keeps the core small, fast, offline, and licence-clean. The core never depends on a model. | Yes — a plugin can be promoted into the core later. |
| D11 | 2 | **One tool bus for core, plugins and MCP.** A plugin is a process speaking JSON-RPC over loopback, described by `manifest.json`. | Native `dlopen` ABIs break on every toolchain bump and cannot be written in other languages. A process boundary is stable, sandboxable, and language-agnostic. | Yes — an in-process fast path can be added for first-party plugins. |
| D12 | 2 | **Chrome rebuilt as top bar + brush sliders + tool row + ibis-style palette popup.** | Phase 1b's single drawer had nowhere to put size/opacity, undo/redo, or the growing tool set. The new shell is the one the rest of V1 fills in. | Yes — it is one Kotlin file the core never sees. |
| D13 | 2 | **A failed shader pass degrades the picture; it never blanks the surface.** | The Phase 2 paper shader failed to compile on device, `init()` returned false, and `draw()` skipped the clear, producing an apparently dead canvas even though input worked. The renderer now clears a page-coloured field when the paper pass is missing, skips only the failed pass, and publishes `GL error N` to the chrome. | Yes — restore the all-or-nothing check once shader validation runs in CI on every device. |
| D14 | 2c | **Freehand input is stabilized, smoothed and simplified before it becomes vector art.** | Moho's reference freehand tools never store raw finger noise: they steady the pointer in screen space, append only every ~3 screen px, then smooth and simplify once on release. Our raw sampling produced shaky lines with hundreds of anchors. The parameters are exposed so the user can dial any of it back. | Yes — every setting is a slider/toggle. |
| D15 | 2c | **A closed stroke can be filled with a solid colour; taper is opt-in.** | Closed shapes are the foundation for masks, point-key deformation and later AI shape editing. Forced taper made every stroke look needle-ended. Moho's taper defaults off, so ours does too. | Yes — `Stroke::filled` and the taper flags are per-stroke. |
| D16 | 2d | **UI target changed from ibis/FlipaClip to the Moho workspace.** | The user chose the full Moho layout: title + tool bar on top, canvas in the middle, Layers panel on the right, tool settings above the timeline, timeline at the bottom. Panels that have no feature yet are placeholders. The ibis-style card survives only as the "Tools" popup. | Yes — it is one Kotlin view; native insets are now four-sided. |
| D22 | direction | **The single reference is Moho Pro vector drawing in a 3D working space.** ibis Paint, FlipaClip and Blender Grease Pencil are abandoned. Layer Z depth + perspective camera + orbit are in V1; bones and rig-driven 2.5D stay out. Point simplification is restricted to freehand anchor lists so removing samples cannot flatten a Bezier curve. |
| D21 | 2h | **The canvas shows the working area, not a paper rectangle.** | The reference screenshot has a cream working area with a thin blue camera-visibility rectangle; our white gridded quad read as a "box inside a box". The paper pass is replaced by a camera frame. The right panel is split into Style (top) and Layers (bottom), matching the reference, instead of a stack of large buttons. | Yes — pure presentation. |
| D20 | 2g | **Landscape enforced at runtime as well as in the manifest.** | The user's device stayed portrait with only the manifest flag, so `MainActivity` also sets `SCREEN_ORIENTATION_LANDSCAPE`. Tool groups now carry Moho-style labels, the Layers panel has a search field and eye/lock indicators, and the timeline exposes its three tab names. | Yes — all decorative; no document behaviour depends on it. |
| D19 | 2f | **Landscape locked; Freehand and Shape are expandable groups.** | The Moho manual groups tools into Draw / Fill / Layer / Camera / Workspace and exposes one Freehand tool plus separate Rectangle/Oval tools. The user asked for a single expandable brush selector and a single Insert Shape button, so those two groups use flyouts while the rest stay direct buttons. | Yes — each flyout entry is a normal tool selection. |
| D18 | 2e | **Vector points are visible by default; stroke and fill colours are separate.** | The user could not tell the art was vector, and outlined shapes looked open. Closed ribbons now repeat the first strip pair so loops really close. Anchors/handles are drawn as triangles over the ink. Add Point inserts an anchor on an existing segment, matching the reference Add Point behaviour. | Yes — `Points` toggle; both colours are per-stroke. |
| D17 | 2d | **Third-party Moho scripts are reference only and stay outside the repo.** | `mohoscripts.com` distributes scripts under GPL-3.0-or-later, which cannot enter a permissive-only codebase. Relevant scripts were saved under `/mnt/sdcard/lua scripts moho/from_mohoscripts/` for behaviour reading; no code was copied into Cosmos. | Yes — delete that folder without affecting the app. |


---

## 15. Delivery, repo & secrets

- **Repo:** public GitHub repo on the user's account. One branch per phase: `phase/0-skeleton`, `phase/1-canvas`, ...
- **Stop gate:** each phase = one commit set / PR + APK artifact; then stop and wait for approval.
- **PAT handling (hard rules):**
  - Never paste a PAT into chat, code, commit messages, logs, or CI files.
  - Authenticate with `gh auth login` on the machine, or a short-lived token in an environment variable that is never echoed.
  - `.gitignore` covers `.env`, `*.keystore`, `local.properties`, `secrets/`.
  - Enable GitHub secret scanning + push protection on the repo.
  - If a token is ever exposed, revoke and rotate it immediately.
- **CI:** GitHub Actions builds `assembleDebug` + native libs and uploads the APK artifact; a `license-check` job fails the build on any GPL/LGPL dependency.

---

## 18. V1 document model (locked)

### 18.1 The invariant that everything else depends on

```
INVARIANT: stroke.id and point.id are stable for the life of the document.
           Editing a stroke may add or remove points, but existing points never
           change id. Deleted ids are never reused.
```

Plugins reference strokes by id, lipsync tracks reference mouth assets by id, and any future rig binds weights to point ids. Re-indexing on edit silently breaks all of them.

### 18.2 Core types (Phase 2, C++)

```cpp
struct Point {
  float x, y, pressure;
  uint32_t id;
  float inX, inY, outX, outY;   // cubic Bezier handles, absolute paper space
  bool hasIn, hasOut;
};
struct Stroke {
  uint32_t id, brush, color, fillColor;
  float width, opacity, taper;
  bool closed;
  std::vector<Point> points;    // anchors, never pixels
};
struct Layer  { uint32_t id; std::vector<Stroke> strokes; /* parentId reserved */ };
struct Document {
  std::vector<Layer> layers;
  int activeLayerIndex;
  float width, height;
  // undo: 64 snapshots of layers, mesh cache is never stored
};
```

Freehand samples are anchors with no handles, so they render as a polyline. Pen-tool and shape anchors carry handles and render as cubic Bezier curves. The mesh is a **derived** value: `densify()` turns anchors into a polyline and `buildStrokeMesh()` turns that into a pressure-tapered ribbon. Both are deterministic — rebuilt, never persisted, never migrated.

### 18.3 Forward-compatible slots (reserved, unused in V1)

| Slot | Unused in V1 | Enables later |
|---|---|---|
| `Layer::parentId` | always 0 | part hierarchy (puppet) |
| Timeline switch/step track | no tracks | mouth chart, blink swaps |
| `Stroke::brush` | brush preset id | per-stroke plugin metadata |

### 18.4 Frames, holds, shots

```
Project → Shot[] → Frame[] → Cel[layerId]
Cel = Stroke[] | ImageRef
Frame.hold = N   // exposure: this drawing is shown for N ticks
```

Layers are global to a shot; cels are per frame. A shot carries a camera track (Phase 8). A hold is an exposure, not a duplicate — duplicating frames for holds is forbidden.

### 18.5 Shot spec + asset registry (the "no guessing" contract)

An agent never describes a shot in prose alone. Every shot names its assets by id:

```json
{
  "shot": "s02_phone_insert",
  "assets": { "character": "kali", "prop": "phone_v2", "style": "kali_look" },
  "camera": { "move": "push_in", "from": 1.0, "to": 1.12 },
  "frames": 24, "fps": 12,
  "continuity": { "hand": "right", "screen": "chat_open", "time": "night" },
  "dialogue": null
}
```

The registry is the user's turnaround / props folder, indexed by id with crop, angle tags and a style frame. The generation plugin assembles the conditioning bundle from those ids; it never invents a design.

### 18.6 Lipsync

- Mouth chart: 8 vector shapes — `rest, MBP, AA, E, O, U, FV, L`.
- Track: **step interpolation only** (a tweened mouth melts).
- Timing: forced alignment → phoneme timeline → quantised to frames (≈2 frames per syllable at 12 fps).
- Propagation plugins must **exclude** the mouth layer; it is composited after propagation.

### 18.7 Brush library (not a raster texture library)

A preset is a bundle of numbers handed to the core: `width, opacity, hardness, taper`. It is **not** document state — the stroke stores its own width/taper — so presets live on the Kotlin edge and the core only sees parameters. 15 presets across `All / Sketch / Ink / Marker / Vector / Airbrush / Fluid`. `hardness` sharpens the fragment-shader edge; `taper` shapes the ribbon ends. No brush image, mask, or alpha texture is stored or sampled anywhere in V1.

### 18.8 Tool bus

```
core tools ─┐
plugins    ─┼─► JSON-RPC 2.0 over 127.0.0.1 ─► MCP server (Phase 6)
MCP client ─┘
```

A plugin = folder with `manifest.json` + an executable. It may add tools, menu entries and timeline tracks. First-party plugins (`gen.frames`, `propagate`, `lipsync`) live in the same repo, in separate folders.

### 18.9 Freehand pipeline (Phase 2c)

```
raw touch (all historical samples)
  → moving-average stabilizer, screen space, default blend 0.77
  → append point only after > 3 screen px
  → on release: smoothStroke (3-point, 0.25 blend) + simplifyStroke (RDP, 2 screen px,
    freehand strokes only — never on pen/shape paths that carry Bezier handles)
  → auto-close if end is within snap radius of start
  → stroke stored as anchors with stable ids; mesh + fill derived on demand
```

Removed points are samples that lie within tolerance of the straight segment between their neighbours. Their ids are retired and never reused; kept anchors keep their ids and handles. Curves with Bezier handles are never simplified, so removing freehand samples cannot change the shape of a curve.

Pressure→width is linear around the nominal width: `lerp(p, 1−0.95a, 1+1.0a)`. All parameters live in `BrushTuning` and are exposed over JNI, so the same values can be set by a plugin later.

---

## 19. UI specification

### 19.1 Tokens

| Token | Value |
|---|---|
| Surface | `#141416` |
| Elevated | `#1E1E23` |
| Elevated high (popup) | `#2A2A31` |
| Accent (active tool, selected frame, primary action) | `#F5325B` |
| Selection (layer) | `#7C5CFF` |
| Audio bar / waveform | `#2E7D5B` / `#4ADE80` |
| Text / dim | `#F2F2F4` / `#8A8A93` |
| Icon / dim | `#C9CBD3` / `#6E7078` |
| Divider | `#22FFFFFF` |
| Radius | 14 dp panels, 10 dp pills |
| Touch target | ≥ 48 dp |

### 19.2 Regions (portrait)

```
┌──────────────────────────────────────────────┐
│ ↶  ↷   Cosmos / Untitled · 1080×1920   ⛶  ⋮  │ 56 dp
├──────────────────────────────────────────────┤
│                  CANVAS                      │
├──────────────────────────────────────────────┤
│ Size     ─────────●──────   12    [■]        │ 62 dp  (brush tools)
│ Opacity  ──────────────●─  100%              │
├──────────────────────────────────────────────┤
│  Move Pencil Brush Marker Eraser Lasso Fill ⋯│ 72 dp
└──────────────────────────────────────────────┘
```

When a lasso selection exists, the 62 dp panel swaps to `N selected · [Delete] [Done]`.

### 19.3 Interactions

1. **Tool slot** → selects immediately; selecting an ink tool loads its default width.
2. **⋯ / More** → ibis-style popup: 2-column icon+label grid, tail pointing at the slot, colour swatches at the bottom; tap outside closes.
3. **Sliders** → drag anywhere on the track row; values apply live to the stroke preview.
4. **Two fingers** anywhere on the canvas → camera, even with a tool selected; the in-progress stroke is discarded.
5. **Disabled actions** grey out rather than disappear.

### 19.4 Phase mapping

| Phase | UI delivered |
|---|---|
| 2 | Top bar, brush sliders, 7-slot tool row, palette popup, undo/redo, selection panel |
| 3 | Layer panel, image import, fill/shape/text tools |
| 4 | Timeline matrix — frame pills, layer rows, holds |
| 5 | Playback strip, audio waveform tracks, onion ghosts |
| 6 | Plugin manager sheet (minimal) |
| 8 | Camera gizmo, export sheet |
| 9 | Motion, haptics, empty states |

### 19.5 Moho workspace (current target, Phase 2d)

```
┌──────────────────────────────────────────────┬────────────┐
│ Cosmos · Vector · N paths        ↶ ↷ ⛶      │            │ 28 dp  title
├──────────────────────────────────────────────┤            │ 48 dp  tools
│ ⇄  ✎  ▉  🖌  ▬  ◯  ⌗  ▧  ▭  ◯  ╱  ⌷  ⋯      │  Layers    │
├──────────────────────────────────────────────┤  ▸ Layer 1 │
│                                              │  Opacity   │
│                  CANVAS                       │  [Brush]   │
│                                              │            │
├──────────────────────────────────────────────┤            │ 62 dp  settings
│ Size  ─────●──────   Opacity ────────●─       │            │
├──────────────────────────────────────────────┴────────────┤
│ ▶  Frame 1 / 1    12 fps   ▢ ▢ ▢ ▢ ▢ ▢ ▢ ▢ ▢ ▢ ▢ ▢      │ 96 dp  timeline
└───────────────────────────────────────────────────────────┘
```

- The paper is fitted into the **canvas rectangle only**; native insets are `(left, top, right, bottom)`.
- Layers and timeline are visual placeholders until Phases 3–5; tapping the timeline explains that.
- The tool bar holds 12 tools + **⋯**, which opens the retained floating tool card.
- Brush library, its tuning toggles and the size/opacity sliders keep working from the right panel and settings strip.

---

### 19.6 Landscape / responsive workspace

When `width > height`, the 16 tools move into a **left vertical column** (2 columns of icons), the title strip stays on top, the Layers panel stays on the right, and the timeline stays at the bottom. Portrait keeps the top tool bar. Native insets are recomputed from `(left, top, right, bottom)` so the paper is always fitted into the actual canvas rectangle, on any screen size.

---

### 19.7 Landscape-only Moho layout

```
┌──┬──────────────────────────────────────┬──────────┐
│  │ undo redo  Cosmos · Vector · N paths │          │ 28 dp
├──┼──────────────────────────────────────┤  Layers  │
│ed│ tool options: Size / Opacity / Steady│  Layer 1 │
│pt│                    [Finish][Delete]  │  Style   │ 48 dp
│fr├──────────────────────────────────────┤  Stroke  │
│er│                                      │  Fill    │
│sh│              CANVAS                  │  Points  │
│fi│                                      │          │
│..├──────────────────────────────────────┴──────────┤
│  │ ◀◀ ◀ ■ ▶ ▶|   Frame 1/1   12fps  ruler 1…24    │ 96 dp
└──┴──────────────────────────────────────────────────┘
```

Left column groups (Moho categories): Draw = Edit/Add Point/Freehand/Eraser/Shape, Fill = Fill/Eyedropper/Lasso, Workspace = Pan/Fit. The Freehand and Shape buttons open flyouts. Android manifest locks `screenOrientation="landscape"`.

---

### 19.8 Reference details copied from Moho's layout

The reference screenshot shows: menu bar; tool-options bar with `Position / Length / Reset / Scale / Angle / Show path / colour`; left toolbox grouped **Bone / Layer / Camera / Workspace / Other**; cream working area with a blue camera rectangle; **Style** panel with colour and line thickness; **Layers** panel with a `Name contains...` search and eye/lock columns; timeline tabs **Channels / Sequencer / Motion Graph** plus Onion Skin / Relative keyframing / Auto-freeze keys; playback controls at bottom-left; red playhead on the ruler. Cosmos 2g mirrors the parts that fit V1; Bone tools and real channels remain out of scope.

---



1 minute at 24 fps = 1,440 frames, drawn **on twos** = 720 drawings.

| Tier | New drawings / min | Wall clock / min | Look |
|---|---|---|---|
| Full animation | 720 | 3–4 h | hand-drawn, highest |
| Limited + pose library | ~200 | 10–20 min | TV anime |
| Pose-swap | ~30 | 2–5 min | motion comic |
| Draft preview (any tier) | — | ≤ 30 s | low-res check |
| Final render of existing art | — | ≤ 30 s | 1080p |

Rules:

- The tier is chosen **per shot**, not per project. A film is normally 80% limited + 20% full.
- Generation plugins draw **key poses only**; inbetweens come from propagation. A plugin that redraws every frame is out of budget and out of spec.
- Camera moves replace redrawing: a 2 s push-in is one drawing + two keys, not 24 drawings.

---

## 21. Moho behaviour reference (read-only, for later phases)

The scripts in `/mnt/sdcard/lua scripts moho` were read for **behaviour and math only**. No code, asset, or identifier was copied into Cosmos. These notes are the queue for later phases — they are not implemented yet unless a phase says so.

### 21.1 Layer / workspace interactions

| Script | Behaviour to adopt later | Phase |
|---|---|---|
| `LK_LayerVisibility` | Toggle visibility of all selected layers together. | 3 |
| `LK_LayerOpacity` | Per-layer opacity with keyframes; colours encode state (green 100%, red 0%, purple preset, orange in-between). | 3 |
| `tk_focus_layer` | "Focus layer": dim everything except the selected layer, toggle on/off. | 3 |
| `AE_ZoomSelection` | Zoom to the current selection (distinct from fit-to-screen). | 3–4 |
| `SZ_SwapViewMode` | Swap view mode (clean view / all guides). | 9 |
| `Mo_LayerInterval` | Layer intervals/exposure for frame-by-frame holds. | 5 |
| `LK_Storyboard` | Storyboard images as a tracing layer under the drawing — matches our `assets/` reference registry by id. | 8 |

### 21.2 Vector tools

| Script | Behaviour to adopt later | Phase |
|---|---|---|
| `ae_transform_points` | Move/scale/rotate selected points; weld key; shift constrains; alt disables weld or scales about centre; shift+scale squashes. | 4 (Edit tool upgrade) |
| `ae_curvature` | Drag sideways to change curvature through selected points; alt keeps peaked points. | 4 |
| `ANM_ROUND_CORNERS` | Round corners by setting curvature and mirroring handles; handles that collapse fall back toward the neighbouring point. | 4 |
| `ss_lm_add_point` | Tap to add a point; weld key; alt disables weld; ctrl reverses sharp corners. Each added point is its **own undo step** (`PrepUndo` on mouse down); a key during click-to-add undoes only the last point (`OnKeyDown`). | 2c / 4 |
| `LM_Eraser` | Erase **parts of a selected shape** (cut the path), not just delete whole strokes. | 3 |
| `MR_CurveTool` | Auto-weld radius 144 px; explicit peaked corners; weld into the middle of an existing curve (splits it). | 2c / 4 |
| `LF_Pencil` | Stabilizer modes, 3 px screen threshold, pressure-to-width, smoothing, simplification, auto-weld, per-end taper. | 2c |

### 21.3 Fake 3D without bones (locked direction)

Bones are **not** required for the face/close-up look:

- A closed vector shape + solid fill is a reusable cut-out.
- Several cut-outs stacked on separate layers (eyeball, iris, pupil, shine, lid) + small per-layer offsets = parallax, read by the eye as depth.
- A closed path used as a **mask** trims eye/mouth art drawn loosely by an AI.
- **Point keys** store a few poses of the same stable-id points; an AI plugin edits those points, the app fills the inbetweens. This is the time-saving path: edit a shape, do not redraw it.

Masks, point keys and layer parallax stay in V1. Full skeleton rigging, LBS/IK, smart bones and 2.5D multiplane remain out of scope.


### 21.4 Behaviour cross-check against the saved Lua scripts

Checked against `from_mohoscripts/` (behaviour only; no code copied).

| Cosmos tool | Reference script | Match today | Gap |
|---|---|---|---|
| Freehand | `LF_Pencil`, `SS_LM_Brush` | Moving-average stabilizer, 3 px screen threshold, linear pressure, smooth+simplify on release, auto-close, per-end taper | Only one stabilizer mode (Moho has pulled-string + inertia); no weld to other curves |
| Add Point | `SS_LM_AddPoint`, `MR_CurveTool` | Tap inserts a stable-id corner anchor on the nearest segment | Moho click-drag extends endpoints and can weld; ours has no drag-to-place |
| Rectangle / Oval | Moho draw-tools manual | 4 anchors, closed, optional fill and outline | No shift-constrain square/circle or alt-centre |
| Paint Bucket / Fill | Moho Fill tools, `LK_MaskSettings` | Tap inside a closed shape toggles its own fill colour | Moho fills a selected shape; ours does not use a selected-shape tool |
| Eraser | `LM_Eraser` | Deletes whole strokes | Moho cuts parts out of a selected shape |
| Select / Edit points | `AE_TransformPoints`, `LK_SelectPoints`, `AE_Curvature` | Move anchors and handles; lasso selects whole strokes by centroid | No point selection, curvature drag, magnet, shear/bend/noise |
| Workspace | Moho manual | Two-finger pan/pinch/rotate, fit-to-screen, double-tap fit | No dedicated zoom/rotate/orbit tools |

### 21.5 Tools added in Phase 2i

- **Transform** (`AE_TransformPoints`): move / scale / rotate the points of the stroke under the finger, about its centroid. One undo step per gesture.
- **Curvature** (`MP_Curvature`, `AE_Curvature`): horizontal drag multiplies the Bézier handle lengths; corner points first gain smooth handles, so the tool works on freehand ink too.
- **Eraser+** (`LM_Eraser`, `HS_SplitSegment`): erasing cuts a stroke into separate vector pieces with new stable ids instead of deleting the whole stroke. Empty pieces are dropped.

### 21.6 3D workspace reference (Phase 2j)

Read before coding: official **Camera Tools** manual, `AE_ResetLayerTransform`, `AE_InvertLayerTransform`, `LK_SetOrigin`, plus the Moho main-window description.

- Moho's working area is a **true 3D space**; layers are mostly 2D but sit at different **depth (Z)** values.
- **Track Camera** moves the camera in X/Y; layers at different depths shift by different amounts → parallax. `alt` moves the camera forward/back.
- **Zoom Camera** changes field of view / focal length, not a 2D scale.
- **Roll Camera** rolls the view; **Pan/Tilt** changes viewing angle (most useful when the camera sits among the layers).
- Layer transform is translation + scale + **rotation Z** (`AE_ResetLayerTransform`); `LK_SetOrigin` defines the point a layer rotates around.

Implementation order for 2j: layer `z / rotX / rotY` → perspective projection in the shaders → camera orbit (yaw/pitch) as the 2-finger twist when 3D mode is on → depth-sorted compositing. Bones remain banned (L4).

### 21.7 Rectangle diagnosis (Phase 2j fix)

Local touch-mimicking harness confirmed the **gesture** is correct: a rectangle drag produces 4 stable-id anchors in order, `closed = true`. Two downstream faults caused the visual problem:

1. Synthetic anchors used `pressure = 1.0`, which the linear pressure map turns into a **2.0x width factor**. Rectangles and pen paths were drawn twice the slider width. Fixed to `pressure = 0.5` (factor 1.0).
2. `buildStrokeMesh()` averaged the tangent at corners of handle-less closed polygons, producing **diagonal miters**. Rectangles now emit two normal pairs per anchor (incoming + outgoing edge), giving square corners.

### 21.8 Script-first corrections (Phase 2j follow-up)

Read again, properly, before changing code:

- **`LM_Eraser` (SS Eraser+):** the eraser stroke is rasterised to a white mask, traced into a vector shape with `TraceWhitePixels`, then applied with `CombineShapes(..., COMBO_SUBTRACT)` to fills; for outlines it finds **segments intersecting the brush shape**, inserts new points at exact crossings, selects point ranges inside the brush, deletes them, and optionally welds. My earlier point-radius deletion was a guess and failed on a two-point straight stroke. Replaced with fine edge sampling + mask test + run splitting + RDP cleanup, which reproduces insert-at-crossing and split behaviour.
- **`MP_Curvature`:** curvature change is `c = c + (newVal - savedVal) / w` where `w` is the mean handle weight, clamped between MIN/MAX curvature; peaked points get their handles aimed at neighbours. Our handle-length scaling is an approximation of this; peak/smooth toggle and angle constrain remain unimplemented.
- **`AE_TransformPoints` / `MR_CurveTool` welding:** auto-weld radius is 12 px; a dragged endpoint snaps to another endpoint, or to the nearest point on a nearby curve (a point is inserted there first). Our auto-close now also snaps a free end onto another stroke's endpoint or edge within the snap radius. True curve merging (two curves becoming one) is still not implemented.

Local touch-mimicking harness now exercises 12 behaviours: freehand, eraser split, fill toggle, pen path handles, add point, transform scale, curvature handles, undo/redo, layer Z, camera orbit, clear, plus rectangle geometry. All 12 pass.

### 21.9 Stroke checkbox semantics (from Moho Style panel)

Moho's `Stroke` checkbox controls whether a shape's outline is **rendered**; the vector path itself stays visible and editable in the working area. Setting our equivalent to false previously made `stroke.color` fully transparent, which hid the path entirely. Now each `Stroke` carries `strokeEnabled`; when false the renderer draws a thin neutral guide line (`1.5 px`, grey) instead of the coloured ribbon. Fill still renders independently.

### 22. Animation output (Phase 3a)

- `Document.frames` holds one stroke list per frame; undo snapshots include frames.
- Timeline buttons: `+` (empty frame), `Dup` (copy current), `Del`, frame cells select, `GIF` exports.
- Playback is the one allowed repeating loop: 12 fps via `Handler.postDelayed`, stopped when paused.
- Export renders each frame through an offscreen FBO to RGBA, quantises to a 3-3-2 palette, and writes a looping GIF89a with a hand-written LZW encoder (`gif_encoder.cpp`). No third-party encoder. Validated locally with ffprobe: 2 frames, 64x64, correct frame count.
