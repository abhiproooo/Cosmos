# PROJECT.md — InkForge

## What

An Android drawing + frame-animation app with a **C++ core**, a **thin Kotlin platform layer**, and an **embedded MCP server** so an agent can draw frame by frame.

## Why

- **Brush feel** in the class of ibis Paint (low latency, pressure/tilt, stabilization, no dropped points).
- **Frame tools** in the class of FlipaClip (timeline, frame select/duplicate/hold, onion skin, playback, FPS).
- **Agent-drivable** over MCP (`frame.add`, `stroke.draw`, `export.*`).
- **Permissive licenses only** — no GPL/LGPL/commercial terms.
- **Low power** — event-driven, idle = 0% CPU, no thermal runaway.

## Stack

| Concern | Library | License |
|---|---|---|
| Window / input | SDL2 | zlib |
| 2D rendering | Skia (GPU backend, GLES 3.0) | BSD-3 |
| Stroke modeling | `google/ink` | Apache-2.0 |
| Active stroke | `androidx.ink` (Kotlin) | Apache-2.0 |
| UI | Retained custom (Skia) | own code |
| MCP transport | cpp-httplib | MIT |
| JSON | nlohmann/json | MIT |
| Plugins | Lua + sol2 | MIT |

## Architecture

```
Kotlin edge (SurfaceView, front-buffer, input, JNI)
        │  narrow JNI
C++ core (canvas · ink · render · anim · mcp · plugin · export)
```

Kotlin exists only at the Android platform edge. All drawing, state, MCP, and plugins are C++.

## Phases

| Phase | Deliverable |
|---|---|
| 0 | Skeleton + CI (empty window, idle ≈ 0) |
| 1 | Canvas (pan/zoom, on-demand render, dirty rects) |
| 2 | Ink + 5 brushes + front-buffer |
| 3 | Layers |
| 4 | Frames + timeline |
| 5 | Onion skin + playback |
| 6 | Export PNG/GIF/MP4 |
| 7 | MCP server |
| 8 | Plugin ABI |
| 9 | Parity tuning |

**Stop after each phase for approval.**

## Budgets

| Metric | Target |
|---|---|
| Active-stroke latency | ≤ 8 ms |
| Pan/zoom | 60 fps (120 capable) |
| Idle CPU | ~0% |
| APK (arm64) | ≤ 40 MB |
| Battery/thermal | regress-gated on reference device |

## Non-goals

Pixel-exact clones of ibis/FlipaClip; 100% C++ (front-buffer is Kotlin); cloud/social/marketplace; AI image generation.

## Source of truth

Full technical spec: `docs/inkforge-spec.md`.
