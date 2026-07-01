# WHstock Build And Device Report

## Baseline Backup

| Field | Value |
|---|---|
| Date | 2026-06-19 |
| Application ID | `ru.whstock.app` |
| Version | `1.0.0` (`versionCode 1`) |
| Backup branch | `backup/pre-polish-2026-06-19` |
| Backup commit | `3d6fdf127fca821aec58d93ff890349f5cfcfb90` |
| Baseline build command | `.\gradlew.bat assembleDebug` |
| Baseline build result | `BUILD SUCCESSFUL` |
| Backup APK | `_backup_2026-06-19/app-original.apk` |
| APK size | `10157419` bytes |
| APK SHA-256 | `4CF3599F8423468A8F18F1DD91946EA1292891BE08FD96E4A9ED765C86AA8AE6` |

The backup commit captures all tracked and untracked worktree content that was
present before the product-polish audit. The APK above was built from that exact
commit and must not be overwritten.

## Physical Test Device

| Field | Value |
|---|---|
| ADB serial | `83002218015343` |
| ADB status before testing | `device` |
| Manufacturer | Urovo |
| Model | P8100 |
| Android | 10 (API 29) |
| Physical size | `1200x1920` |
| Physical density | `320 dpi` |
| Initial accelerometer rotation | `0` |
| Initial user rotation | `3` |

All visual and interaction evidence for this audit must come from this physical
device and every ADB command must use `-s 83002218015343`.

## Audit Status

- Step 0 baseline backup: complete.
- Step 1 baseline installation and screen inventory: complete.
- Step 2 non-mutating functional and adaptive verification: complete.
- Step 3 fixes and after-evidence: complete.
- Final debug APK build and physical installation: complete.
- Local document editor verification for all five document types: complete.
- Settings save verification for all six categories: complete.
- Physical size/density matrix: complete.

## Baseline Run Notes

- The baseline APK installed successfully on serial `83002218015343`.
- Cold launch completed successfully and the Android crash buffer was empty.
- Initial landscape kiosk evidence was captured successfully.
- During manual-search testing, opening the soft keyboard exposed a layout issue
  recorded as `KIOSK-001` in `UI_AUDIT.md`.
- The host ADB transport subsequently stopped servicing `adb shell` commands
  while still listing the device as connected. The local ADB server was
  restarted once successfully; the condition repeated after the keyboard test.
  No application result is inferred from commands that did not complete.
- Baseline product search `LP001`, characteristic selection, customer product
  card, A4 collection, login cancel, and valid PIN login have physical-device
  evidence. Manager opens on the Receive registry with the full rail visible.
- Baseline P1 issues identified at this stage were: keyboard hiding kiosk search
  controls, bottom action centers overlapping the Urovo touch-inset, and the
  kiosk screensaver replacing an active login dialog. All three are fixed and
  physically re-tested in the completion sections below.

## Scanner Fix Verification (2026-06-20)

- Added the Urovo system scan channel `android.intent.ACTION_DECODE_DATA` with
  the `barcode_string` payload while retaining the existing HID and USB serial
  paths.
- Kiosk HID input now submits on Enter, Numpad Enter, or Tab even while the
  inline search field owns focus.
- Every kiosk scan now displays the received code and starts product search.
  A4 collection is completed before the latest product card is opened.
- `./gradlew.bat :app:assembleDebug`: passed.
- `./gradlew.bat :app:testDebugUnitTest`: passed.
- Final debug APK SHA-256:
  `F7B46C262AE02C7A3FED053C4BF5DCD82F9763E2094008A4DB7E560E0476E501`.
- Urovo broadcast scan and HID Enter scan both opened the expected `LP001`
  product card on physical serial `83002218015343`.
- Manager PIN and manager product search now submit by hardware Enter.
- All five manager registries, Settings, Scanner settings and return-to-kiosk
  were physically exercised without a crash.
- Kiosk keyboard uses `adjustPan`; lower A4/login actions were moved into the
  Urovo-safe touch area; the login dialog retained partial input for 65 seconds.
- Kiosk and manager were verified in physical portrait and landscape. The
  portrait manager rail/actions/table were made responsive and no longer clip.
- Local create/save/close/reopen operations are verified. Only real HTTP
  delivery and posting inside 1C remain deferred to the future 1C test base.

## Completed Kiosk And Manager Audit (2026-06-20)

- Customer ProductCard top/bottom content, scrolling, auto-close pause and the
  fixed warehouse order were verified on the physical tablet.
- Temporary manager mode, exit, manager search, all inline product editors,
  stock edit/add, bulk edit, manual rate and independent 1C refresh were tested
  without saving business changes.
- All six settings categories and all five new-document dialogs were opened;
  document dialogs were cancelled without creating records.
- PRICE payload code was audited: accounting-currency price, RUB snapshots,
  FX rate and currency are serialized; `SENT` state stores the returned 1C ref.
- Added regression tests for warehouse ordering and price snapshots.
- Forced unit-test run: `BUILD SUCCESSFUL`.
- Final `:app:assembleDebug`: `BUILD SUCCESSFUL`.
- Final APK: `app/build/outputs/apk/debug/app-debug.apk`, 9,138,056 bytes.
- Final APK SHA-256:
  `BD09826C1AE150263A8D18971D30CB2D9641519B0030BF2F566626137CCC410B`.
- Final APK installed with `adb install -r`; cold launch and `LP001` scan passed,
  Android crash buffer was empty.
- Remaining external risk: only the configured 1C HTTP service can prove that
  a PRICE document is actually posted with `ДокументОбъект.Провести()`.

## Final Android-Only Completion Pass (2026-06-21)

- Saved one valid local line through each physical editor: RECEIVE, MOVE,
  WRITEOFF, STOCKIN and PRICE.
- Closed and reopened RECEIVE; the saved line remained available.
- Copied the Room database together with WAL/SHM and confirmed all five active
  test documents and their type-specific fields directly in SQLite.
- PRICE stored `4600.00` RUB, `46.000000` UE, rate `100.00000000` and currency
  `UE`; MOVE stored `A1 -> C-14`, and stock operations retained warehouse,
  cell and meters.
- Exercised Save in all six settings categories. Printer refresh with no server
  configured returned without an application crash.
- Verified kiosk layout at native `1200x1920 / 320 dpi`, compact
  `800x1280 / 240 dpi`, and high-scale `1200x1920 / 420 dpi`. Lower actions
  remain reachable by scrolling where the available dp height is smaller.
- `git diff --check` passed and no unfinished `TODO`, `FIXME` or
  `NotImplementedError` remains under `app/src/main` or `app/src/test`.
- Forced `:app:testDebugUnitTest :app:assembleDebug --rerun-tasks` passed with
  all 50 tasks executed. The final APK was installed on Urovo P8100.
- The original app database, DataStore and WorkManager files were restored from
  `_device_backup_2026-06-20/app-data.tar` after testing. Display settings were
  restored to `1200x1920`, `320 dpi`, rotation `3`; clean launch produced no
  crash-buffer entry.

## Streaming Kiosk Editing (2026-06-21)

- Added manager QR recognition for `EMP:`, `EMP_PIN:`, `LOGIN:`, `MANAGER:`,
  `WHMGR:` and the prompt-only `MANAGER_MODE` command.
- Scanning `MANAGER_MODE` over a product keeps that product open and enters
  temporary manager mode after PIN verification.
- Consecutive scans are serialized. A dirty product is written to the Room
  pending queue before search for the next code begins; a local write failure
  blocks the switch and shows an error.
- Pending product state overlays server/cache results, so rescanning a product
  immediately or after process restart shows the locally saved values.
- Today's active batch stays in `pending_product_edits` and is not placed in
  outbox every 15 minutes. `Send all`/`Finish editing` finalizes it; unfinished
  batches are finalized automatically after the calendar day changes.
- Compatible outbox documents are merged by day and business key: price
  currency/type, stock warehouse, write-off warehouse/reason, or move
  direction. Repeated prices keep the latest line; compatible stock/move lines
  are summed.
- WorkManager now retries both document outbox rows and product metadata/photo
  edits. Successful retry deletes only the exact `editId`, protecting a newer
  concurrent edit of the same article.
- Pending rows use an internal article-plus-characteristic key, so two
  characteristics of one article cannot overwrite each other in the queue.
- Auto-documents keep the original edit timestamp when a previous-day batch is
  finalized later, preserving correct daily grouping across midnight.
- Physical Urovo evidence: product -> manager QR command -> PIN -> edit -> next
  scan; Room contained the saved pending edit before any outbox finalization.
- Forced unit tests and debug assembly passed with all 50 tasks executed.
- Final APK: `app/build/outputs/apk/debug/app-debug.apk`, 9,357,302 bytes.
- Final APK SHA-256:
  `264CE1DD6FE3D55DF11AABB7D486D1F63F9ADC00BC5C5BC6A41BD68C7CDDC7C3`.

## Urovo Product Card Without Scrolling (2026-06-21)

- Added a dedicated `layout-sw600dp-land` product card for the Urovo P8100
  class (`960x600dp` at the device's native landscape configuration).
- Kiosk and manager cards use a fixed two-column viewport instead of a page
  `ScrollView`; stock rows use a compact 44dp landscape item layout.
- LP001 physically verified with its long product name, price, article, brand,
  width, density, composition, three fixed-order warehouses and all applicable
  actions visible simultaneously.
- Kiosk timer is one line and the `Оставить` action is no longer clipped.
- Manager mode physically verified with rate controls, search, finish editing,
  both print actions, stock editing/addition, sync and bulk field editing all
  inside the native `1920x1104` app viewport.
- Evidence: `screenshots/after/urovo_kiosk_product_final_verified.png`,
  `screenshots/after/urovo_manager_product_final_verified.png` and matching
  `ui-dumps/urovo_*_product_final_verified.xml` files.
- Forced `:app:testDebugUnitTest :app:assembleDebug --rerun-tasks` passed with
  all 50 tasks executed; the APK was installed and exercised on the Urovo.
- Final APK: `app/build/outputs/apk/debug/app-debug.apk`, 9,159,872 bytes.
- Final APK SHA-256:
  `DF03ABFC102EF0E5629FE8929CEC7F3109865E9909070F30D89C3519A4FE5BF1`.

## Manager Product Card Redesign (2026-06-21)

- Removed growing session and queue labels from the top action bar. `В КИОСК`,
  rate controls, search and `Завершить правку` now keep fixed positions.
- Added a dedicated compact manager status bar below stocks. Session count,
  unsaved state and queue are separate readable elements instead of one long
  concatenated string.
- Clarified action states: `Сохранить правку`, `К отправке: N` and
  `Изменений нет`; the upload icon is shown only for queued sending.
- Physically verified the worst-case state on Urovo P8100: `3 правки`,
  `Не сохранено` and `Очередь 3` with every navigation, product, stock, print
  and editing action visible inside the native viewport without page scrolling.
- Opened and checked manual rate, product search, price, name, article, brand,
  width, density, composition, stock edit/add and bulk field dialogs. Queue and
  guarded exit flows were also verified; disconnected print/1C actions returned
  control without a crash.
- Forced `:app:testDebugUnitTest :app:assembleDebug --rerun-tasks` passed with
  all 50 tasks executed. The final APK was installed on the physical Urovo.
- Test mutations were removed by restoring the pre-flow Room/DataStore backup;
  the restored app launched with an empty Android crash buffer.
- Final APK: `app/build/outputs/apk/debug/app-debug.apk`, 9,161,230 bytes.
- Final APK SHA-256:
  `205F3DCDFAADFBE7CCA8495A4EF7B3FD5CF2A3353A43D240E9A498F13DFC2C03`.

## Product Field Grid Redesign (2026-06-22)

- Replaced the visually uneven product attribute arrangement with a strict
  `2 + 2 + 1` grid: article/brand, width/density and full-width composition.
- Every field uses the same 52dp height, 10dp horizontal inset, fixed label and
  value metrics, one-line ellipsis and an 8dp outlined surface.
- Kiosk fields use a calm cream outline without edit affordances. Manager fields
  use a restrained indigo outline and aligned pencil icons while preserving the
  full-card click target and all existing editor dialogs.
- Field visibility now hides the complete field container instead of leaving a
  label or empty background behind.
- Physical Urovo geometry check: four half-width fields are `522x104 px`, the
  composition field is `1052x104 px`; all five are clickable and inside the
  native viewport with print and stock actions still visible.
- Forced `:app:testDebugUnitTest :app:assembleDebug --rerun-tasks` passed with
  all 50 tasks executed; the final APK was installed on the physical Urovo.
- Final APK: `app/build/outputs/apk/debug/app-debug.apk`, 9,162,777 bytes.
- Final APK SHA-256:
  `4CA6A4911DD8627AFBB234FEF9E90F3879C154DF25FF5ED78B48ECE16E03A5B6`.

### Adaptive Field Continuation

- Extended the field system from the Urovo-specific layout to all five
  `fragment_product_card.xml` resource qualifiers.
- Shared runtime metrics now keep values centered and single-line with ellipsis;
  minimum touch/read heights adapt to phone, portrait tablet and compact
  landscape classes without duplicating layouts.
- Legacy `bg_attr_chip` now uses the same cream outlined surface, preventing a
  flash or fallback to the old filled beige style before product rendering.
- All qualifiers contain the complete field ID contract and compile through the
  same ViewBinding class.
- Forced unit tests and debug assembly passed with all 50 tasks executed; APK
  installed successfully on Urovo.
- Final APK: `app/build/outputs/apk/debug/app-debug.apk`, 9,162,814 bytes.
- Final APK SHA-256:
  `AA88C054B55CDAD89FE0C84DA7AB6F7F781C6E3BA9387A996DDC75642C43D946`.
