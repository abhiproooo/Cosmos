# AGENTS.md — InkForge build-agent contract

Read this before every phase. It exists so the work does not drift.

## Mission

Build **InkForge** exactly as defined in `docs/inkforge-spec.md`, **one phase at a time**, stopping at every gate.

## Scope lock (do not divert)

- Build an **original** app. Never decompile, clone, reimplement, or redistribute FlipaClip, ibis Paint, or any third-party app. Never point REA at them.
- **Stack is fixed:** C++20 core · SDL2 · Skia · `google/ink` · retained custom UI (Skia-drawn) · cpp-httplib · nlohmann/json · optional Lua/sol2 plugins.
- **Banned:** ImGui, Qt, Flutter, React Native, Unity, Godot. Kotlin is allowed **only** in the thin front-buffer/platform layer.
- **No free-running loops in app code.** Event-driven only: one-shot `Choreographer.postFrameCallback` per invalidation; playback re-arms only while `playing == true`.
- **Permissive licenses only.** The `license-check` CI job must stay green. No GPL/LGPL.
- **No features outside the current phase.** If it is not in the phase's acceptance criteria, it waits.

## Repo & branches

- Public repo: `<owner>/inkforge` (owner set at hand-off).
- One branch per phase: `phase/0-skeleton`, `phase/1-canvas`, ...
- One PR per phase; squash-merge only after the stop gate is approved.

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

## Coding rules

- C++20; RAII; no exceptions across the JNI boundary.
- Rendering is a pure function of state + dirty rects; one draw per invalidation.
- Dirty-rect compositing; layer cache; idle = 0% CPU.
- Every phase ships tests (`tests/unit`, `tests/golden`).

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
