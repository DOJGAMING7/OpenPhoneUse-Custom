# OpenPhoneUse Custom Build — Master Continuation Plan (`PLAN.md`)

> **Purpose:** Persistent single source of truth so any new AI chat can resume this project instantly if a conversation limit is hit.
> **Last Updated:** 2026-12-23
> **Current Rule:** We are working **strictly step-by-step locally**. Do **NOT** commit, push, or trigger GitHub Actions builds until the user explicitly says to build.

---

## 1. Strict Working Rules (MUST FOLLOW)

1. **Step-wise only:** Apply **only** the exact step requested by the user. Do **not** build, push, or run CI until explicitly told.
2. **No unrequested changes / no UI bloat:** Do **not** invent extra cards, decorative badges, info banners, helper-text walls, duplicated settings rows, or redesigns.
3. **Preserve clean v1 UI:** Keep the exact clean v1.0 layout, spacing, typography, grouped chevron cards, and Material You Dynamic Color styling from commit `246f39c`.
4. **Preserve launcher icon:** Keep `@mipmap/ic_launcher` and adaptive icon files completely unchanged unless explicitly asked.
5. **No automatic package installs:** Running on Termux (no `java`/`JDK`, no `ANDROID_HOME`). Never run `pkg install` / `apt` without permission.
6. **Build method:** Only when told to build → commit on `main`, push to `origin` (`DOJGAMING7/OpenPhoneUse-Custom`), and monitor `.github/workflows/build-apk.yml` via `gh`.
7. **Update this `PLAN.md` after every step** so the next chat always knows exact current state, changed files, and pending steps.

---

## 2. Exact Repository & Build State

- **Local Path:** `/data/user/0/ai.antigem/files/home/projects/__pycache__/OpenPhoneUse`
- **Git Remote `origin`:** `https://github.com/DOJGAMING7/OpenPhoneUse-Custom.git` (public, branch `main`)
- **Git Remote `upstream`:** `https://github.com/joungminsung/OpenPhoneUse.git` (base commit `db3a107`)
- **Current HEAD:** `246f39c` — `feat: OpenPhoneUse v1.0 Custom Build with Material You PiP logo bubble & spring animations`
- **Package / Namespace:** `com.phoneuse`
- **Debug `applicationId`:** `com.phoneuse.skydive` (`defaultConfig.applicationId = "com.phoneuse"` + `debug.applicationIdSuffix = ".skydive"`)
- **Stack:** Kotlin `2.5.0`, AGP `9.5.3`, Compose BOM `2026.09.00`, OkHttp `5.5.1`, kotlinx.serialization `1.13.0`, DataStore `1.3.0`, `minSdk = 30`, `targetSdk = 36`, `compileSdk = 37`, JDK `17` (Temurin in CI)
- **GitHub CLI:** Authenticated as `DOJGAMING7` (scopes: `repo`, `workflow`, `codespace`, `gist`, `read:org`)
- **GitHub Actions Secrets:** None configured yet (`gh secret list` returned empty on 2026-12-23)

### Kept Verified Green Build (v1.0)
- **Run ID:** `51272688641` (`success`, commit `246f39c`, ~59.9 MB zip)
- **Run Page:** https://github.com/DOJGAMING7/OpenPhoneUse-Custom/actions/runs/51272688641
- **Artifact ID:** `17636982236` (`app-debug-apk`)
- **Direct Download (GitHub browser sign-in required):** https://github.com/DOJGAMING7/OpenPhoneUse-Custom/actions/runs/51272688641/artifacts/17636982236

### Reverted / Deleted Builds (Do NOT Re-Apply Blindly)
On 2026-12-23, the user tested v1.1 patches and reverted `main` back to exact v1 (`246f39c`), deleting GitHub Actions runs `51281108489`, `51288628354`, `51291473323`, and `51272712565`.
- **Why reverted:** Later patches introduced unwanted UI clutter/wrappers/redesigns, broke the clean v1 UI feel the user liked, and complicated provider setup instead of keeping things clean and step-by-step.
- **Lesson for future chats:** Do **not** blindly re-introduce the old v1.1 redesigns (`OpenDojHomeScreen`, removed bottom bar, bloated Settings cards, etc.) unless the user explicitly requests a specific piece in a numbered step.

---

## 3. Existing Codebase & Working v1.0 Features (at `246f39c`)

### UI & Theme
- `app/src/main/java/com/phoneuse/ui/theme/Theme.kt` — `PhoneUseTheme` with Android 12+ Material You Dynamic Color (`dynamicDarkColorScheme` / `dynamicLightColorScheme`), Light/Dark support, harmonized `PuColors`, native fallback on older versions.
- `app/src/main/java/com/phoneuse/ui/MainActivity.kt` — Clean v1.0 5-tab bottom `TabBar`: **Control** (`Screen.CHAT`), **Scripts** (`Screen.SCRIPTS`), **Memory** (`Screen.MEMORY`), **History** (`Screen.HISTORY`), **Settings** (`Screen.SETTINGS`).
- `app/src/main/java/com/phoneuse/ui/FloatingPiPWindowManager.kt` — Draggable/collapsible Material 3 floating PiP overlay:
  - Minimized: `48dp × 48dp` circular app launcher logo bubble (`packageManager.getApplicationIcon(...)` / `R.mipmap.ic_launcher` fallback), spring `animateContentSize` (`DampingRatioMediumBouncy`, `StiffnessMediumLow`), `AnimatedVisibility` `fadeIn+scaleIn`, breathing pulse while active, press feedback, smooth `ValueAnimator` left/right edge-snap docking, animated status ring (`primary` = AI, `tertiary` = `🔓 YOU`, `error` = Strike-7).
  - Expanded: `20dp` logo, `[🔒 AI / 🔓 YOU]` lock pill, `0.1s` stopwatch, `⏹` Abort, `▴` collapse, `✕` close, `Chat / Act / AUTO` modes, `M:OFF / M:AUTO / M:ON` Master AI toggle, `in / out / sum` tokens, live SSE thoughts/content, scrollable mini-chat log, focus-safe keyboard handling (`FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN` restored on Send/collapse), rotation bounds clamping.
- `app/src/main/java/com/phoneuse/ui/scripts/ScriptsScreen.kt` — Folder-organized sub-scripts editor + 0-API Run button.
- `app/src/main/java/com/phoneuse/ui/history/HistoryScreen.kt` — Lifetime stats, expandable layer-tagged step logs, 1-tap Re-Run.
- `app/src/main/java/com/phoneuse/ui/settings/SettingsScreen.kt` — Root Settings hub.
- `app/src/main/java/com/phoneuse/ui/settings/CustomBuildSettingsSection.kt` — v1.0 custom controls (PiP toggle, Master AI mode segmented row, Test & Confirm Screen, Study App 5m, OpenCode Zen free presets, Primary targets, Web Rescue keys, JSON Export/Import).
- `app/src/main/java/com/phoneuse/ui/settings/ModelsPage.kt`, `GeneralPages.kt`, `SettingsIndex.kt`, `Permissions.kt`, `PermissionsPage.kt`, `LicensesScreen.kt`.

### Visual Overlay & Bitmap Safety
- `app/src/main/java/com/phoneuse/ui/FrameLineCompositor.kt` — Shared lines (solid Cyan move, dashed Amber prediction, dashed Red trap), labels, calibrated 8×8 grid. Always copies via `bitmap.copy(Bitmap.Config.ARGB_8888, true)`; never recycles caller-owned / `AtomicReference` bitmaps.
- `app/src/main/java/com/phoneuse/ui/VisualLineOverlayView.kt` — Non-touchable (`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`) system overlay.

### Screen Capture, Metrics & Accessibility
- `app/src/main/java/com/phoneuse/screen/ScreenMetricsHelper.kt` — Live `WindowManager.currentWindowMetrics` + rotation (`HORIZONTAL` / `VERTICAL`) + coordinate clamping.
- `app/src/main/java/com/phoneuse/screen/ScreenSelfTester.kt` — Auto-Calibrate + Test & Confirm Screen (with 300ms post-tap hash check helper).
- `app/src/main/java/com/phoneuse/screen/SmartCaptureRouter.kt` — Chooses `TAKE_SCREENSHOT` vs `MEDIA_PROJECTION`; remembers `userDeclinedProjectionThisSession`.
- `app/src/main/java/com/phoneuse/screen/MediaProjectionCaptureService.kt` — Android 14/15/16 foreground service (`foregroundServiceType="mediaProjection"`), calls `startForeground(...)` before `getMediaProjection(...)`.
- `app/src/main/java/com/phoneuse/screen/LiveScreenStreamManager.kt` — Continuous RAM `ImageReader` streaming (720p max side, 60% JPEG), `MediaProjection.Callback.onStop()` cleanup, safe `AtomicReference<Bitmap?>` (no unsafe recycling).
- `app/src/main/java/com/phoneuse/service/AccessibilityDeviceController.kt` — Checks `HumanControlLockManager.isHumanControlled` and clamps `(x, y)` inside `[1..width-1, 1..height-1]` in `tap`, `longPress`, `swipe`.

### AI Networking, Orchestration & Safety
- `app/src/main/java/com/phoneuse/network/UniversalAiAdapter.kt` — Auto-detects dialect (Gemini AI Studio SSE `inlineData`, Anthropic `/messages`, OpenAI-compatible `/chat/completions` incl. OpenRouter, NVIDIA NIM, OpenCode Zen free presets `deepseek-v4-flash-free` / `nemotron-3-ultra-free` / `big-pickle` / `mimo-v2.5-free`, Groq, Ollama, custom URLs with optional blank key). Strict `15s` OkHttp read timeout. `textOnly = true` strips all images for Main Solver.
- `app/src/main/java/com/phoneuse/network/ModelFailoverRouter.kt` — Ordered fallback chains with `60s` cooldown on HTTP `429`, `5xx`, image errors, or timeouts.
- `app/src/main/java/com/phoneuse/app/CompatibleEndpoints.kt` — Includes `OpenCode Zen` preset (`https://opencode.ai/zen/v1/`).
- `app/src/main/java/com/phoneuse/app/CustomBuildConfigStore.kt` — Persists `CustomBuildSettingsData` JSON (`filesDir/app_memory/custom_build_config.json`).
- `app/src/main/java/com/phoneuse/agent/SmartOrchestrator.kt` & `SmartEscalationGate.kt` — 3-Tier ladder (Level 1 native scripts → Level 2 Master AI vision → Level 3 text-only Main Solver).
- `app/src/main/java/com/phoneuse/agent/LiveTelemetryTracker.kt` — `0.1s` stopwatch, tokens, live SSE thoughts/content, mini-chat log.
- `app/src/main/java/com/phoneuse/agent/HumanControlLockManager.kt` — `[🔒 AI / 🔓 YOU]` lock + auto-yield on `isPassword`, OTP, CAPTCHA.
- `app/src/main/java/com/phoneuse/agent/StuckEscalationManager.kt` — Repeat-radius (`<35px`) + unchanged-screen tracker; Strike 2 triggers Web Rescue; Strike 7 suspends via `CompletableDeferred` (never ends task), unlocks screen, asks user, saves guidance, resets strikes, resumes.
- `app/src/main/java/com/phoneuse/tools/WebRescueSearchTool.kt` — `web_search` tool (Tavily & OpenRouter `:online`), registered conditionally in `ToolRegistry.kt`.

### Memory, Scripts & History
- `app/src/main/java/com/phoneuse/memory/ScriptFolderManager.kt` — Folder-organized sub-scripts (`filesDir/scripts/`), seeds `chess/openings`, `chess/prediction-lines`, `chess/smart-traps`, supports `WRITE_SUBSCRIPT[folder/name]: ...`.
- `app/src/main/java/com/phoneuse/script/NativeScriptEngine.kt` — 0-API local commands (`OPEN_APP:`, `GRID:`, `WAIT_TURN:`, `DRAW_AND_MOVE:`, `PRED:`, `TRAP:`, `TAP:`, `HANDOFF_TO_AI:`).
- `app/src/main/java/com/phoneuse/memory/AppMemoryStore.kt` — Per-app learned rules, unresponsive dead zones, full JSON Export/Import.
- `app/src/main/java/com/phoneuse/memory/AppPlaybookManager.kt` — 5-minute Study Mode + `GamePlaybook` JSON (`BoardBounds`, `squareToCoordinates`, `TAP_TWO_SQUARES` vs `DRAG`).
- `app/src/main/java/com/phoneuse/memory/TaskHistoryStore.kt` — Persistent task sessions, duration, tokens, layer-tagged steps (`NATIVE_SCRIPT`, `MASTER_AI`, `MAIN_SOLVER`, `WEB_RESCUE`, `HUMAN`).
- `app/src/main/java/com/phoneuse/app/AppGraph.kt` — Process-wide singleton wiring.

### Manifest & CI
- `app/src/main/AndroidManifest.xml` — Declares `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, and `.screen.MediaProjectionCaptureService`.
- `.github/workflows/build-apk.yml` — Runs `./gradlew assembleDebug` on JDK 17 Temurin, uploads `app/build/outputs/apk/debug/app-debug.apk` as `app-debug-apk`.

---

## 4. Technical Gotchas (Do Not Break)

1. **`OverlayLifecycleOwner` API:** Methods are `resume()`, `pause()`, and `destroy()` — NOT `onCreate()` / `onDestroy()`.
2. **`CompatibleEndpointsTest`:** Every preset with `needsKey = false` must start with `http://localhost:`; every non-local preset must start with `https://`.
3. **`ToolSpecsPinTest`:** Pins default `ToolRegistry.modules(d)` order/schemas when `d.context == null`. Always register custom modules conditionally with `d.context?.let { ... }`.
4. **`AndroidManifest.xml` permissions:** Keep permissions deduplicated (no duplicate `<uses-permission>` entries).
5. **No local JVM/SDK:** Use Python brace/paren checks and careful manual Kotlin/import audits before pushing; actual compile/APK verification happens in GitHub Actions only when user says to build.
6. **In-place APK updates (if requested later):** `applicationId` for debug is `com.phoneuse.skydive`; monotonic `versionCode` + 4 GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) are needed for seamless updates without uninstalling.

---

## 5. Step-by-Step Progress Log

| Step | Status | Summary | Files Touched |
|------|--------|---------|---------------|
| Base | DONE | Cloned `joungminsung/OpenPhoneUse`, built v1.0 Custom Build (`246f39c`), green APK run `51272688641` (artifact `17636982236`). Reverted later v1.1 patches per user request. | See Section 3 |
| Step 0 | DONE | Created this persistent `PLAN.md` continuation file (local only, no push/build). | `PLAN.md` |
| Step 1 | DONE (local) | Removed Skydive pill from chatbox (`Composer.kt`), wired Settings `Skydive` row to universal `FloatingPiPWindowManager`, removed `Main Solver` / duplicate custom provider forms from `CustomBuildSettingsSection.kt` (uses native `AI models` only), deleted `Display` from Settings (`SettingsScreen.kt`, `GeneralPages.kt`, `SettingsIndex.kt`, `SettingsIndexTest.kt`), locked in-place APK updates (`applicationId=com.phoneuse.skydive`, monotonic `versionCode`, persistent keystore secrets wiring in `app/build.gradle.kts` + `build-apk.yml`). No commit/push/build yet. | 9 files (+63/−113) |
| Step 2 | DONE (local) | Added full device-control tools (`DeviceActionTools.kt`: `open_app`, `tap`, `tap_index`, `long_press`, `swipe`, `scroll`, `type_text`, `press_key`, `back`, `home`, `recents`, `wait`, `batch`, `draw_lines`, `clear_lines`, `save_memory`, `save_script`, `web_search`, `done`) + wired multi-step loop & indexed `TreeCompressor` UI tree into `SmartOrchestrator.kt` with `700ms` settle wait, Strike-2 Web Rescue, Strike-7 Pause & Ask. Zero UI changes. No commit/push/build yet. | `tools/DeviceActionTools.kt`, `agent/SmartOrchestrator.kt` |
| Step 3 | DONE (local) | Moved `Scripts` and `Memory` tabs out of bottom `TabBar` (leaving `Control`, `History`, `Settings`) into Settings chevron rows (`SettingsScreen.kt`); added `+` New Chat button on left of `ChatScreen.kt` top bar; added toggleable `Show thinking ▾` / `Hide thinking ▴` live `reasoning_content` viewer in both `ChatScreen.kt` and `FloatingPiPWindowManager.kt`, and streamed `reasoning_content` from `ChatCompletionsClient.kt`. No commit/push/build yet. | `MainActivity.kt`, `SettingsScreen.kt`, `ChatScreen.kt`, `FloatingPiPWindowManager.kt`, `ChatCompletionsClient.kt` |
| Step 4 | DONE (local) | Added non-touchable floating Mouse / Precision Cursor overlay (`ui/PrecisionCursorOverlay.kt`) with smooth gliding, click ripple, crosshair dot, and 3.5s auto-hide; added `cursor_move`, `cursor_click`, `cursor_double_click`, `cursor_long_press`, `cursor_drag`, `cursor_hide`, `double_tap`, `copy_text`, `paste_text`, and `select_all` to `DeviceActionTools.kt`, passing `context` from `SmartOrchestrator.kt`. Confirmed `tap`, `tap_index`, `long_press`, `double_tap`, `swipe`, `scroll`, `type_text`, `copy_text`, `paste_text`, and `select_all` are all wired. No commit/push/build yet. | `ui/PrecisionCursorOverlay.kt`, `tools/DeviceActionTools.kt`, `agent/SmartOrchestrator.kt` |
| Step 5 | DONE (local) | Added direct **OPENPHONEUSE DEV** personality (`App -> Model` mode — Master AI routing deferred until after this succeeds) in both `AgentPrompt.kt` and `SmartOrchestrator.kt`. Greets warmly (`"Hey! I'm OPENPHONEUSE DEV — what would you love to open, change, or do on your phone?"`) and acts immediately on open/control commands without chatbot refusal. No commit/push/build yet. | `agent/AgentPrompt.kt`, `agent/SmartOrchestrator.kt` |
| Step 6 | DONE (local) | Expanded the AI's private internal script workspace (`filesDir/scripts/`, completely isolated from `/storage/emulated/0` device storage) with `list_scripts`, `read_script`, `save_script`, `append_script`, `run_script`, and `delete_script` in `DeviceActionTools.kt`; injected workspace script catalog into `SmartOrchestrator.kt`; instructed `AgentPrompt.kt` to always use the private workspace instead of user device storage / File Manager unless explicitly asked. No commit/push/build yet. | `tools/DeviceActionTools.kt`, `agent/SmartOrchestrator.kt`, `agent/AgentPrompt.kt` |
| Step 7 | DONE (local) | Created first-start `FirstRunSetupDialog.kt` (permissions check for Accessibility/Overlay/Notifications, live `Check & Test All Tools` including test cursor glide & test Cyan line draw, and full Tutorial incl. drawing lines); added re-openable `Tutorial & Tool Check` row in `GeneralPages.kt` (`AdvancedPage`); added foolproof single-arrow `draw_line(x1,y1,x2,y2,label,kind)` with auto `VisualLineOverlayView.attachIfPermitted()` in `DeviceActionTools.kt`; updated `AgentPrompt.kt` with full self-knowledge & tutorial guidance. No commit/push/build yet. | `ui/onboarding/FirstRunSetupDialog.kt`, `tools/DeviceActionTools.kt`, `agent/AgentPrompt.kt`, `ui/MainActivity.kt`, `ui/settings/GeneralPages.kt` |
| Step 8 | DONE (local) | Made Live Screen Sharing (`MediaProjection` + `ImageReader`) strictly opt-in from Settings (`CustomBuildSettingsSection.kt` switch → `MediaProjectionCaptureService.start/stop`) so it never prompts on every normal task. Persisted toggle in `SmartCaptureRouter.kt` and loaded on startup in `AppGraph.kt`. No commit/push/build yet. | `screen/SmartCaptureRouter.kt`, `ui/settings/CustomBuildSettingsSection.kt`, `app/AppGraph.kt` |
| Step 9 | DONE (local) | Enhanced startup script matching (`# ON_TASK:` / `<app>/open` in `ScriptFolderManager.kt`); added `Learn & Save Important Notes` toggle + 1-tap `🔒 Lock / 🔓 Unlock` screen control button in `CustomBuildSettingsSection.kt`; added `get_screen()`, `screenshot()`, and `ask_user("question")` (unlocks screen so user can help, then resumes!) in `DeviceActionTools.kt`; added live task narration (`STATUS` chat updates), auto-learn prompt hook, and auto screenshot/vision escalation on tough/stuck tasks in `SmartOrchestrator.kt`. No commit/push/build yet. | `memory/ScriptFolderManager.kt`, `tools/DeviceActionTools.kt`, `agent/SmartOrchestrator.kt`, `ui/settings/CustomBuildSettingsSection.kt` |
| Step 10 | DONE (local) | Subtle native Compose motion polish keeping v1 UI exact: `Crossfade` (`180ms`) screen transitions in `MainActivity.kt`; spring `animateContentSize` + `AnimatedVisibility` on `Show thinking ▾` bar in `ChatScreen.kt`; spring `animateContentSize` + `AnimatedVisibility` on expandable session step logs in `HistoryScreen.kt`. Built & verified green: run `51300828673` (commit `b2f24d7`, artifact `17647594717`). | `MainActivity.kt`, `ChatScreen.kt`, `HistoryScreen.kt` |
| Fix 1 | DONE (local) | Auto-strip images in `ChatCompletionsClient.kt` when server rejects multimodal/image data (`--enable-multimodal`, `does not support image`, `image_url`, etc.) — caches `baseUrl|model` in `noImages` and retries seamlessly as text-only with UI tree. No commit/push/build yet. | `model/ChatCompletionsClient.kt` |
| Fix 2 | DONE (local) | Fixed `+ New Chat` in `ChatViewModel.kt` & `ChatScreen.kt` (switches to empty `ChatView.TOPIC` with `_current = null` so old timeline messages immediately clear without deleting history/keys/scripts/memory); added per-message `messageThoughts` map in `LiveTelemetryTracker.kt`, per-turn reset in `ChatCompletionsClient.kt`, and per-message `Show thinking ▾` / `Hide thinking ▴` toggle directly inside every assistant message in `MessageList.kt` (displays `reasoning_content` or step trace). No commit/push/build yet. | `ChatViewModel.kt`, `ChatScreen.kt`, `LiveTelemetryTracker.kt`, `ChatCompletionsClient.kt`, `MessageList.kt` |
| Fix 3 | DONE (local) | Hardened `ChatCompletionsClient.kt` against generic HTTP `400`/`422` refusals ("The model rejected this request. Check the request fields"): sends plain string `content` when no images are attached, and progressively strips optional fields (`reasoning_effort` → `stream_options` → `image_url`) with automatic retry before failing. No commit/push/build yet. | `model/ChatCompletionsClient.kt` |
| Fix 4 | DONE (local) | Added clean 2-option Provider setup in `CustomBuildSettingsSection.kt`: (1) **Master AI (DeepSeek · Supports Images)** with `Save` + `Test` ping, and (2) **Model (NVIDIA · Text-Only)** with `Save` + `Test` ping (`textOnly = true` strictly enforced, zero images sent). Updated default `solverPrimary` in `CustomBuildConfigStore.kt` to NVIDIA (`https://integrate.api.nvidia.com/v1/`). No commit/push/build yet. | `ui/settings/CustomBuildSettingsSection.kt`, `app/CustomBuildConfigStore.kt` |
| Fix 5 | PENDING | *Waiting for user's next request or "build"* | — |

---

## 6. How a New Chat Should Resume

1. Read this file (`OpenPhoneUse/PLAN.md`) first.
2. Run `cd OpenPhoneUse && git status -s && git log -1 --oneline` to confirm local state matches the Step Log above.
3. Ask for or continue the next numbered step — **do NOT commit, push, or trigger a build until the user explicitly says to build**.
4. After completing each step, update Section 5 (`Step-by-Step Progress Log`) and any changed facts in `PLAN.md`.
