# WHstock UI Audit: Urovo P8100

## Scope

- Physical device only: Urovo P8100, serial `83002218015343`.
- Android 10 (API 29), physical display `1200x1920`, density `320 dpi`.
- Baseline commit: `3d6fdf127fca821aec58d93ff890349f5cfcfb90`.
- Baseline APK: `_backup_2026-06-19/app-original.apk`.
- Evidence directories: `screenshots/before`, `screenshots/after`, `ui-dumps`, `logs`.

## Findings

| ID | Screen | Element | Expectation | Actual result | Problem | Priority | Evidence | Status |
|---|---|---|---|---|---|---|---|---|
| KIOSK-001 | Kiosk landscape | Manual search input with soft keyboard | Input and submit action remain available while typing | `adjustResize` collapsed the tablet layout; Activity now uses `adjustPan`, preserving the field and IME Search action | Fixed | P1 | `screenshots/after/kiosk_keyboard_adjust_pan.png`, `ui-dumps/after_kiosk_keyboard_adjust_pan.xml` | Passed |
| KIOSK-002 | Kiosk landscape | Manual product search | A known article opens a deterministic result or a clear error | `LP001` is accepted and opens the characteristic picker; no crash is present | No | — | `screenshots/before/search_lp001_immediate.png`, `logs/search_lp001_logcat.txt` | Passed |
| DIALOG-001 | Characteristic picker | Characteristic cards/radios | Either characteristic can be selected and checked state follows selection | Second card changes radio state from unchecked to checked | No | — | `screenshots/before/characteristic_second_selected.png`, `ui-dumps/before_characteristic_second_selected.xml` | Passed |
| DIALOG-002 | Characteristic picker | Confirm selection | Selected characteristic opens its product card | `Тёмный / 150см` opens product card for article `LP001` at `4740 ₽` | No | — | `screenshots/before/product_customer_landscape.png` | Passed |
| PRODUCT-001 | Customer product card | Automatic close and UI-tree capture | Card remains inspectable long enough to inventory interactive elements | `Не закрывать` disables auto-close; complete top/bottom UI trees were captured, all content scrolls and the fixed stock order is visible | No | — | `screenshots/after/remaining_product_customer_paused_atomic.png`, `ui-dumps/remaining_product_customer_top_paused.xml` | Passed |
| PRODUCT-002 | Manager product card | Editable product fields | Every editable field opens a usable dialog and can be cancelled without mutation | Name, article, brand, width, density, composition and bulk edit dialogs opened and cancelled successfully | No | — | `screenshots/after/dialog_name.png`, `dialog_articul_valid.png`, `dialog_bulk_edit.png` | Passed |
| PRODUCT-003 | Manager product card | Warehouse, cell and meters | Existing rows and add-row action expose all stock fields without changing data on cancel | Edit and add dialogs show warehouse, cell and meters; all three stock rows retain `Магазин`, `Склад`, `Розница` order | No | — | `screenshots/after/dialog_stock_edit.png`, `dialog_stock_add.png`, `ui-dumps/manager_stock.xml` | Passed |
| RATE-001 | Manager product card | Manual rate and refresh from 1C | Manual entry and network refresh are separate actions with clear feedback | Manual dialog opens only from the rate panel; refresh icon independently reports `URL сервера не настроен` and does not open/save manual input | No | — | `screenshots/after/dialog_rate_manual.png`, `rate_refresh_result.png` | Passed |
| KIOSK-003 | Kiosk A4 panel | `Открыть A4` | Full button area is tappable and opens preview | Action was moved from center `y=984` to safe center `y=920`; center tap opens the A4 buffer | Fixed | P1 | `screenshots/after/a4_center_safe_final.png`, `ui-dumps/after_kiosk_safe_bottom_final.xml` | Passed |
| KIOSK-004 | Kiosk A4 panel | Enable A4 collection | Status and action visibly switch to collection mode | Status becomes `0/10 • сбор`, action becomes `Идёт сбор A4`; no crash | No | — | `screenshots/before/kiosk_a4_enabled.png`, `ui-dumps/before_kiosk_a4_enabled.xml` | Passed |
| KIOSK-005 | Kiosk landscape | Bottom actions near Android navigation bar | Entire visible button bounds accept taps | Hero/search were compacted and both lower actions moved 64 px upward; center taps at `y=920` and `y=950` work | Fixed | P1 | `screenshots/after/a4_center_safe_final.png`, `screenshots/after/login_center_safe_final.png` | Passed |
| KIOSK-006 | Kiosk / login dialog | Screensaver while a modal or keyboard is active | Screensaver is suspended while the user is entering credentials; modal state is preserved | Idle timer now waits while Activity is not focused; after 65 s the dialog and partial PIN `12` remained intact | Fixed | P1 | `screenshots/after/login_dialog_after_65s.png`, `ui-dumps/after_login_dialog_after_65s.xml` | Passed |
| LOGIN-001 | Manager login | Cancel | Dialog closes and returns to unchanged kiosk | Cancel works | No | — | `screenshots/before/manager_login_cancelled.png` | Passed |
| LOGIN-002 | Manager login | Valid PIN / hardware Enter | Valid PIN opens manager without requiring a touch tap | PIN `1234` with Enter opens `Приёмка`; Enter/Numpad Enter are handled explicitly | No | — | `screenshots/after/manager_login_enter_fixed.png` | Passed |
| MANAGER-001 | Manager registry landscape | Navigation and registry controls | Every manager section switches correctly without overlap or crash | Receive, Move, Write-off, Stock-in and Prices all switch title, color and selected rail item correctly | No | — | `screenshots/after/manager_move.png`, `manager_writeoff.png`, `manager_stockin.png`, `manager_prices.png` | Passed |
| MANAGER-002 | Manager rail | `Настройки` / `В киоск` | Both lower service actions are physically tappable | Settings opens including its lowest Scanner category; `В киоск` returns to the full kiosk | No | — | `screenshots/after/settings_open.png`, `settings_scanner_section.png`, `manager_exit_to_kiosk.png` | Passed |
| MANAGER-003 | Manager product search | Hardware Enter | Enter starts search and opens the requested manager product card | Dialog now shares one submit path for button, IME and hardware Enter | Fixed | P1 | `screenshots/after/manager_search_enter_fixed.png` | Passed |
| MANAGER-004 | Manager portrait | Rail, actions and table | All manager controls remain visible without horizontal clipping | Rail reduced to 180dp; search and action buttons use two responsive rows; headers use portrait-safe weights | Fixed | P1 | `screenshots/after/manager_portrait_final_verified.png` | Passed |
| SETTINGS-001 | Settings landscape | All categories | Every settings category opens and remains usable on the physical tablet | Connection, warehouses, card display, printing, scanner and data/modes were opened without overlap or crash | No | — | `screenshots/after/settings_categories.png`, `settings_warehouses.png`, `settings_data.png` | Passed |
| DOCUMENT-001 | Manager registries | New-document dialogs | Each registry creates the matching draft form and cancellation leaves no document | Receive, move, write-off, stock-in and price forms showed the correct type/date and were cancelled | No | — | `ui-dumps/dialog_create_document.xml`, `dialog_create_valid_move.xml`, `dialog_create_valid_price.xml` | Passed |
| DOCUMENT-002 | Document editors | Local save and lifecycle | Every document type saves its type-specific line; a document can be closed and reopened without losing data | RECEIVE, MOVE, WRITEOFF, STOCKIN and PRICE lines were saved on the physical tablet and verified directly in Room; RECEIVE was closed and reopened | No | — | `screenshots/after/receive_line_saved.png`, `move_line_saved.png`, `writeoff_line_saved.png`, `stockin_line_saved.png`, `price_line_saved_final.png`, `_e2e_all_docs.db` | Passed |
| SETTINGS-002 | Settings | Save actions | Every settings category exposes a usable save action and retains the complete settings object | Connection, warehouses/documents, display, printing, scanner and data/modes were saved; printer refresh without a configured server failed cleanly without a crash | No | — | `ui-dumps/settings_connection_saved.xml`, `settings_warehouses_bottom.xml`, `settings_display_bottom.xml`, `settings_printing_test.xml`, `settings_scanner_save_test.xml`, `settings_data_test.xml` | Passed |
| ADAPTIVE-001 | Kiosk | Size and density matrix | Controls remain readable, non-overlapping and reachable on tablet/scanner display variants | Verified at native 1200x1920/320 dpi, compact 800x1280/240 dpi and 1200x1920/420 dpi; compact/high-scale variants scroll to lower actions | No | — | `screenshots/after/adaptive_native_1200x1920_320.png`, `adaptive_800x1280_240.png`, `adaptive_800x1280_240_bottom.png`, `adaptive_1200x1920_420.png` | Passed |
| SCAN-001 | Kiosk | Integrated barcode scanner | Every scan displays its code, starts product search and opens the latest product card | Urovo broadcast and focused-field HID Enter both open `LP001`; crash buffer is empty | Fixed | P1 | `screenshots/after/scanner_broadcast_lp001.png`, `screenshots/after/scanner_hid_enter_lp001.png` | Passed |
| FLOW-001 | Product card | QR manager entry | A manager command scanned after a product preserves the card and opens manager access | `MANAGER_MODE` opened the temporary-manager PIN dialog over `LP001`; PIN enabled editing without leaving the product | Fixed | P1 | `ui-dumps/flow_final_login.xml`, `screenshots/after/flow_03_temporary_manager.png` | Passed |
| FLOW-002 | Product card | Consecutive scan after edit | Current edit is durably stored before the next product is shown | Width edit was stored in Room as `pending_product_edits` before switching; current-day batch had no premature document/outbox rows | Fixed | P1 | `screenshots/after/flow_final_width_saved.png`, `_flow_final.db` | Passed |
| FLOW-003 | Product card | Restart recovery | Saved local edit remains visible after process restart | PRICE edit survived force-stop; rescanning `LP001` showed `4600 ₽` from the persisted queue | Fixed | P1 | `screenshots/after/flow_06_after_restart_now.png`, `_flow_test.db` | Passed |
| FLOW-004 | Sync | Compatible document batching | Compatible edits reach 1C as one daily payload without mixing incompatible groups | PRICE groups by day/currency/price type, write-off/stock-in by warehouse, MOVE by direction; repeated price lines keep latest value | Fixed | P1 | `SyncRepositoryFlushTest.kt`, `ProductEditCoordinatorTest.kt` | Passed |
| ADAPTIVE-002 | Product card on Urovo P8100 | Kiosk and temporary manager | Product details and all actions fit the native landscape viewport without page scrolling | Added a dedicated `sw600dp-land` two-column product layout and compact stock rows; physically verified LP001 with long name/composition and three warehouses in both modes | Fixed | P1 | `screenshots/after/urovo_kiosk_product_final_verified.png`, `screenshots/after/urovo_manager_product_final_verified.png`, `ui-dumps/urovo_kiosk_product_final_verified.xml`, `ui-dumps/urovo_manager_product_final_verified.xml` | Passed |
| MANAGER-005 | Urovo product card | Session, dirty state and pending queue | Manager status remains readable without moving or clipping navigation/actions | Session count, unsaved state and queue are separated into a dedicated status bar below stocks; verified with `3 правки`, `Не сохранено`, `Очередь 3` simultaneously | Fixed | P1 | `screenshots/after/manager_redesign_final_heavy.png`, `ui-dumps/manager_redesign_final_heavy.xml` | Passed |
| PRODUCT-006 | Urovo product fields | Kiosk display and manager editing | Product attributes use a level, readable grid with consistent touch targets | Replaced the uneven `3 + 2` filled-chip layout with a `2 + 2 + 1` outlined grid; all fields are 52dp high, values share baselines, composition spans the full row, and manager fields expose aligned edit icons | Fixed | P1 | `screenshots/after/fields_redesign_manager_final.png`, `ui-dumps/fields_redesign_manager_v1.xml` | Passed |
| ADAPTIVE-003 | All product-card qualifiers | Phone, portrait tablet and wide landscape | Product-field styling and alignment remain consistent when Android selects another layout | All five `fragment_product_card.xml` variants share the outlined surfaces, full-container visibility, single-line ellipsis and adaptive minimum heights: 56dp phone, 60dp tablet portrait, 52dp compact landscape | Fixed | P1 | `ProductCardFragment.kt`, `bg_attr_chip.xml`, `bg_product_field.xml`, `bg_product_field_editable.xml` | Passed |

## Screen Inventory

### Kiosk: Landscape, Initial State

Evidence: `screenshots/before/kiosk_initial_landscape.png`,
`ui-dumps/before_kiosk_initial_landscape.xml`.

| Element | Resource ID | Type | Initial state |
|---|---|---|---|
| Article/barcode input | `manual_search_input` | Text input | Enabled, focused, empty |
| Find product | `manual_search_button` | Button | Enabled |
| Enter as manager | `login_button` | Button | Enabled |
| Enable A4 collection | `a4_toggle_button` | Button | Enabled |
| A4 item list | `a4_panel_list` | List | Empty, focusable |
| Open A4 | `a4_preview_button` | Button | Enabled |

Initial visual assessment: the full kiosk workflow fits the physical landscape
viewport; labels are legible and no control overlaps the Android navigation bar.

### Characteristic Picker: LP001

Evidence: `screenshots/before/characteristic_dialog.png`,
`ui-dumps/before_characteristic_dialog.xml`.

| Element | Resource ID | Initial state |
|---|---|---|
| First characteristic card | `char_card` | Enabled; first radio checked |
| Second characteristic card | `char_card` | Enabled; second radio unchecked |
| Cancel | `picker_cancel` | Enabled |
| Confirm selection | `picker_confirm` | Enabled |

### Customer Product Card: LP001, Dark / 150 cm

Evidence: `screenshots/before/product_customer_landscape.png`.

Visible content is aligned and legible. Physical scroll testing covered the
composition, summary, all stock rows, print actions and auto-close control.

### Manager Login Dialog

Evidence: `screenshots/before/manager_login_top_tap.png`,
`ui-dumps/before_manager_login_top_tap.xml`.

| Element | Resource ID | State |
|---|---|---|
| QR/PIN input | `password_input` | Enabled, focused |
| Password visibility | `text_input_end_icon` | Enabled |
| Cancel | `login_cancel_button` | Enabled; verified |
| Login | `login_confirm_button` | Enabled; PIN `1234` and hardware Enter verified |

The dialog itself fits landscape without the keyboard and exposes all actions.
Screensaver interaction is unsafe and is recorded as `KIOSK-006`.

### Manager Registry: Receive

Evidence: `screenshots/before/manager_home_landscape.png`,
`ui-dumps/before_manager_home_landscape.xml`.

| Element | Resource ID | State |
|---|---|---|
| Receive | `custom_nav_receive` | Enabled, selected |
| Move | `custom_nav_move` | Enabled |
| Write-off | `custom_nav_writeoff` | Enabled |
| Stock-in | `custom_nav_stockin` | Enabled |
| Prices | `custom_nav_price` | Enabled |
| Settings | `nav_rail_settings_button` | Enabled |
| Return to kiosk | `nav_rail_logout_button` | Enabled; lower-inset risk |
| Registry search | `search_input` | Enabled |
| Product card search | `manager_search_button` | Enabled |
| Send all | `send_all_button` | Disabled for empty queue |
| Create document | `create_button` | Enabled |
| Document list | `list` | Empty, focusable |

## Deferred Tests

Only server-side 1C verification is deferred. The user explicitly confirmed
that no test 1C base is currently connected and requested completion of the
Android application first.

- The Android app's local create/edit/save/close/reopen and outbox paths are
  verified. Actual HTTP delivery, creation of UNF objects and the server-side
  `ДокументОбъект.Провести()` call require the future 1C test base.
- Direct physical authentication by a real employee QR remains an integration
  check because the disconnected tablet has no employee directory. Command QR
  plus PIN is physically verified; `EMP:`, `EMP_PIN:`, `LOGIN:`, `MANAGER:` and
  `WHMGR:` parsing/authentication paths are implemented and unit-tested.
