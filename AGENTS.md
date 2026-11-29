# AGENTS.md — Cosmos build-agent contract

Read this before every phase. It exists so the work does not drift.

## Mission

Build **Cosmos** exactly as defined in `docs/inkforge-spec.md`, **one phase at a time**, stopping at every gate.

## Scope lock (do not divert)

- Build an **original** app. Never decompile, clone, reimplement, or redistribute FlipaClip, ibis Paint, or any third-party app. Never point REA at them.
- **Stack is fixed:** C++20 core · Kotlin `SurfaceView` + JNI · OpenGL ES 3.0 via EGL · `google/ink` · retained custom UI (own widgets) · cpp-httplib · nlohmann/json · optional Lua/sol2 plugins.
  - **SDL2 is out** (Kotlin `SurfaceView` already owns the window and input).
  - **Skia is deferred to Phase 2**; Phase 1 renders through a thin GLES3 `Renderer` interface so it can be swapped in without touching canvas logic.
- **Banned:** ImGui, Qt, Flutter, React Native, Unity, Godot. Kotlin is allowed **only** in the thin front-buffer/platform layer.
- **No free-running loops in app code.** Event-driven only: one-shot `Choreographer.postFrameCallback` per invalidation; playback re-arms only while `playing == true`.
- **Permissive licenses only.** The `license-check` CI job must stay green. No GPL/LGPL.
- **No features outside the current phase.** If it is not in the phase's acceptance criteria, it waits.

## Repo & branches

- Public repo: `abhiproooo/Cosmos` — <https://github.com/abhiproooo/Cosmos>
- `main` is always green. One branch per phase: `phase/0-skeleton`, `phase/1-canvas`, ...
- One PR per phase; squash-merge only after the stop gate is approved.
- CI is the only compiler (the host is aarch64 with no JDK/NDK). Keep pushes small and single-purpose.

## Phase discipline

Phases 0–9 are defined in the spec. After **each** phase:

1. Build passes.
2. Phase acceptance tests pass.
3. Report (format below).
4. **STOP.** Wait for explicit approval before starting the next phase.

## Build-error loop (bounded and honest)

When a build fails, fix it automatically, but within limits:

- Max **8 iterations** per phase.
- Each iteration: read the **full** log → classify (`toolchain` | `dependency` | `code` | `test` | `license`) → apply the **smallest root-cause fix** → rebuild.
- **Forbidden:** `|| true`, skipping/ deleting failing tests, `--no-verify`, disabling `license-check`, committing secrets, force-pushing over history to hide a failure.
- After 8 failed iterations: **stop**, report the blocker, the failing command, and the last log excerpt. Do not improvise a workaround.

## Secrets

- Never accept, print, log, or commit a PAT or token.
- Authenticate with `gh auth login` on the machine, or a short-lived token in an env var that is never echoed.
- `.gitignore` must cover `.env`, `*.keystore`, `local.properties`, `secrets/`.
- If a secret is ever exposed: revoke + rotate immediately, and report it.

## Known failure modes (do not repeat)

These are real failures from this repo, not hypotheticals. `PROJECT.md` has the matching guardrails.

| Mistake | Rule |
|---|---|
| Used `android-actions/setup-android@v3`; it broke when the runner forced Node 24 | Never add an action that is not actively maintained. `ubuntu-latest` already provides the SDK + NDK — use it. |
| Could not read CI logs without admin (403) | Debug only through `$GITHUB_STEP_SUMMARY` (public) and the `build-log` artifact. Never ask for admin. |
| Bundled several new native dependencies at once | **One new native dependency per phase**, only on top of a green build. |
| Kotlin `external fun` in a `companion object` changes the JNI symbol to `..._00024Companion_...` | Declare native methods as **instance** members of the class that calls them. |
| Rewrote a whole workflow to fix one step | One change per iteration. The diff must point at a single cause. |
| Pushed unchecked YAML/CMake | Syntax-check the workflow locally before pushing; let the summary step surface CMake/NDK errors. |

## Coding rules

- C++20; RAII; no exceptions across the JNI boundary.
- All JNI entry points are called from the Android UI thread only. If that ever changes, add locking — do not assume it.
- Rendering is a pure function of state + dirty rects; one draw per invalidation.
- Dirty-rect compositing; layer cache; idle = 0% CPU.
- Every phase ships tests (`tests/unit`, `tests/golden`) once there is logic to test.

## Report format (after every phase)

```
Phase: N — <name>
Status: PASS | BLOCKED
Changed: <files/areas>
Tests: <pass/fail counts>
Artifact: <APK path or CI artifact URL>
Perf: <latency, fps, idle CPU>
Blockers: <none | details>
Next: <phase N+1, awaiting approval>
```

## When blocked

Stop and ask. Do not widen scope, swap libraries, or invent requirements to get unblocked.
