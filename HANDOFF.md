# WHstock Native handoff

## Current state

- Branch: `codex-urovo-p8100-polish-2026-06-19`
- Android package: `ru.whstock.app`
- Last tested device: Urovo/P8100, serial `83002218015343`
- A debug APK with the latest work was installed on the connected Urovo via `adb install -r`.

## Recent work

- Unified and polished kiosk/product/document UI for tablet workflows.
- Improved kiosk search: manual article search stays separate from barcode scan flow.
- Added manager QR handling and manager-mode refinements.
- Added local pending product edit coordination and PRICE outbox generation.
- Added daily PRICE upsert contract:
  - Android sends `priceBatchKey`.
  - Android sends `upsertDailyPriceDocument=true`.
  - Middleware validates the key and serializes same-batch PRICE posts in-process.
  - `MIDDLEWARE_SPEC.md` documents the required 1C behavior.
- Added/updated unit tests for sync payloads, grouping, price snapshots, scanner helpers, pending edit storage, and product edit coordination.
- Added current Android interaction map: `WHSTOCK_INTERACTION_MAP.md`.
- Current UX goal progress:
  - Phase 1: kiosk scan/search cleanup and dialog/status polish committed.
  - Phase 2: autosave/outbox sync and recovery guidance committed.
  - Phase 3: shared design token pass started for manager status surfaces.
  - Remaining: align more screens, run full Android QA matrix, then performance pass.

## Important files

- Android app: `app/src/main`
- Android unit tests: `app/src/test`
- Middleware: `server.js`, `sync.js`, `db.js`, `middleware-config.js`
- Middleware/API contract: `MIDDLEWARE_SPEC.md`
- Build files: `settings.gradle`, `build.gradle`, `app/build.gradle`, `gradle/`, `gradlew.bat`

## Commands

Run from the project root:

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
node --check server.js
```

ADB path on the original Windows machine:

```powershell
%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe
```

Install and launch on a connected tablet:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" devices -l
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" shell monkey -p ru.whstock.app -c android.intent.category.LAUNCHER 1
```

## Continue on another computer

1. Unzip the transfer archive.
2. Open the unzipped project folder in Codex or Android Studio.
3. Ask Codex: `Прочитай HANDOFF.md и продолжи работу с проектом.`
4. For the active UX goal, also ask Codex to read `WHSTOCK_INTERACTION_MAP.md`.
5. Run `.\gradlew.bat :app:assembleDebug` to confirm the Android build.

## Notes

- There is no configured git remote in the original workspace.
- The transfer archive should contain a real `.git` directory created from a local clone, not the original worktree `.git` pointer file.
- Temporary files such as build outputs, logs, screenshots, UI dumps, local databases, and backup archives are not required for continuing development.
