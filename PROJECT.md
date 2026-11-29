# PROJECT.md — Cosmos

> Live project board. If it is not checked here, it is not done.
> Spec: [`docs/inkforge-spec.md`](docs/inkforge-spec.md) · Agent contract: [`AGENTS.md`](AGENTS.md)

## What

An Android drawing + frame-animation app with a **C++ core**, a **thin Kotlin platform layer**, and an **embedded MCP server** so an agent can draw frame by frame.

## Why

- **Brush feel** in the class of ibis Paint (low latency, pressure/tilt, stabilization, no dropped points).
- **Frame tools** in the class of FlipaClip (timeline, frame select/duplicate/hold, onion skin, playback, FPS).
- **Agent-drivable** over MCP (`frame.add`, `stroke.draw`, `export.*`).
- **Permissive licenses only** — no GPL/LGPL/commercial terms.
- **Low power** — event-driven, idle = 0% CPU, no thermal runaway.

## Stack

| Concern | Library | License | Status |
|---|---|---|---|
| Window / input | Kotlin `SurfaceView` + JNI | platform | ✅ in use (SDL2 dropped) |
| Graphics API | OpenGL ES 3.0 via EGL (NDK) | platform | ✅ Phase 1 |
| 2D renderer | thin GLES3 renderer behind a `Renderer` interface | own code | ✅ Phase 1 |
| Path/text renderer | Skia | BSD-3 | ⏸ decision at Phase 2 |
| Stroke modeling | `google/ink` | Apache-2.0 | ⬜ Phase 2 |
| Active stroke | `androidx.ink` (Kotlin) | Apache-2.0 | ⬜ Phase 2 |
| UI | Retained custom (own widgets) | own code | ⬜ Phase 4 |
| MCP transport | cpp-httplib | MIT | ⬜ Phase 7 |
| JSON | nlohmann/json | MIT | ⬜ Phase 7 |
| Plugins | Lua + sol2 | MIT | ⬜ Phase 8 |

Two stack changes from the v0.1 spec, both flagged for approval:

1. **SDL2 removed.** A Kotlin `SurfaceView` already owns the window, and input arrives through `MotionEvent`. SDL2 would be a second window/input system for no gain.
2. **Skia deferred.** Phase 1 uses a thin GLES 3.0 renderer behind a `Renderer` interface. Skia builds are slow and fragile in CI, so it is evaluated at Phase 2 (where text, paths, and blend modes actually start to matter) instead of blocking the canvas.

## Architecture

```
Kotlin edge (SurfaceView, front-buffer, input, JNI)
        │  narrow JNI
C++ core (canvas · ink · render · anim · mcp · plugin · export)
```

Kotlin exists only at the Android platform edge. All drawing, state, MCP, and plugins are C++.

---

## Phase map (live)

Legend: ✅ done · 🚧 in progress · ⏸ awaiting your approval · ⬜ not started

| # | Phase | Deliverable | Status | Gate criteria (how *you* verify) |
|---|---|---|---|---|
| 0 | Skeleton & CI | Gradle + NDK + JNI + CI | ✅ PASS | APK builds in CI; `libcosmos.so` loads |
| 1 | Canvas | SurfaceView → EGL → GLES 3.0, 2-finger drag/pinch/rotate, single-finger pan gated by the tool | ✅ PASS | Open app: white paper on dark desk; **2 fingers** drag + pinch + rotate; **1 finger** pans only with Move selected; **no** motion when idle |
| 1b | Editor shell | FlipaClip-style top bar + collapsible bottom tool drawer, 7 tools, fit-to-screen | ✅ PASS | Tap the handle: drawer slides; pick Pencil: single finger stops panning; tap ⌗: canvas re-fits |
| 2 | Ink & brushes v1 | `google/ink` modeler, front-buffer active stroke, 5 brushes, pressure | ⬜ | Draw a 5 s scribble: line follows the pen, no gaps, no missed samples |
| 3 | Layers | add/rename/hide/lock/opacity/merge/delete + layer cache | ⬜ | 8 layers, hide one → instant, only that layer recomposites |
| 4 | Frames & timeline | add/duplicate/delete/hold/select/reorder, filmstrip, FPS | ⬜ | 100-frame doc; tap a thumbnail → canvas switches; drag reorders |
| 5 | Onion skin & playback | prev/next onion, tint, opacity, loop playback, scrub | ⬜ | Play at 12 fps; count 120 frames in 10 s — no skipped frame |
| 6 | Export | PNG sequence, GIF, MP4 (MediaCodec) | ⬜ | Exported PNG is pixel-identical to the canvas |
| 7 | MCP server | WebSocket JSON-RPC on `127.0.0.1:8765`, tool surface | ⬜ | `adb forward` → agent draws 10 frames → export MP4 |
| 8 | Plugin ABI | `dlopen` loader, `ink_plugin_entry`, sample plugin, Lua host | ⬜ | Drop a `.so` in, restart, new MCP tool appears |
| 9 | Parity tuning | brush feel vs ibis, timeline UX vs FlipaClip | ⬜ | Side-by-side video: no visible latency or skipping |

**Stop gate:** after every phase the agent stops, reports, and waits for your explicit approval.

### Phase log

| Date | Phase | Result | Evidence |
|---|---|---|---|
| 2026-11-29 | 0 | PASS | [run 46231612823](https://github.com/abhiproooo/Cosmos/actions/runs/46231612823) · `cosmos-debug-apk` 790.6 KB |
| 2026-11-29 | 1 | PASS | [run 46232501828](https://github.com/abhiproooo/Cosmos/actions/runs/46232501828) · `cosmos-debug-apk` 807.7 KB · **runtime check needed on your device** |
| 2026-11-29 | 1b | PASS | [run 46233722488](https://github.com/abhiproooo/Cosmos/actions/runs/46233722488) · **gesture/UI check needed on your device** |

### How to watch

1. **This table** — the single source of truth for what is done.
2. **Actions tab** — every push triggers a build: <https://github.com/abhiproooo/Cosmos/actions>
3. **Run page → Artifacts** — `cosmos-debug-apk` is the installable APK.
4. **Run page → Summary** — on failure, the build error is written there publicly, so no token is needed to debug.

---

## Recurring mistakes → permanent guardrails

Every failure we have hit, and the rule that stops it coming back.

| # | Mistake | Guardrail now in place |
|---|---|---|
| 1 | `android-actions/setup-android@v3` broke (Node 20 → forced Node 24) | Never use unmaintained actions. `ubuntu-latest` already ships the Android SDK + NDK; the workflow relies on that and pins nothing extra. |
| 2 | Agent could not read CI logs (403 without admin) | `Publish build failure summary` writes grep'd errors + last 150 log lines to `$GITHUB_STEP_SUMMARY`. Public, token-free. |
| 3 | No local Android build possible (host is aarch64; no JDK/NDK) | CI is the only compiler. Therefore: **small commits, one concern per push**, so a red run has one suspect. |
| 4 | Temptation to add Skia + SDL2 + Ink in one go | **One new native dependency per phase**, and only after the previous build is green. |
| 5 | Kotlin `external fun` inside a `companion object` renames the JNI symbol (`..._00024Companion_...`) | Native methods are declared as **instance** members of the class that uses them. |
| 6 | Editing the whole workflow to fix one step | One change per iteration; the diff of a red run must point at one cause. |
| 7 | Guessing whether YAML/CMake is valid | Workflow YAML is syntax-checked locally before every push; CMake/NDK errors are surfaced by the summary step. |
| 8 | Silent scope drift (SDL2/Skia) | Any stack change is written into this file **and** the spec decision log, then reported to you. |
| 9 | Unbounded fix loops burning CI minutes | `AGENTS.md` caps a phase at **8 build iterations**, then stop and report. |
| 10 | A free-running render loop draining battery | Event-driven only: one-shot `Choreographer.postFrameCallback` per invalidation; the callback never re-posts itself. |

---

## Budgets

| Metric | Target | Phase measured |
|---|---|---|
| Active-stroke latency | ≤ 8 ms | 2 |
| Pan/zoom | 60 fps (120 capable) | 1 |
| Idle CPU | ~0% | 1 |
| APK (arm64) | ≤ 40 MB | 6 |
| Battery/thermal | regress-gated on reference device | 9 |

## Non-goals

Pixel-exact clones of ibis/FlipaClip; 100% C++ (front-buffer is Kotlin); cloud/social/marketplace; AI image generation.

## Source of truth

Full technical spec: `docs/inkforge-spec.md` (its §16 decision log records every deviation from v0.1).
