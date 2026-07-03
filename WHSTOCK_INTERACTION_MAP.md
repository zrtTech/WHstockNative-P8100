# WHstock interaction map

## Purpose

This file is the current Android/Urovo interaction map for the ongoing UX goal.
It tracks every high-value human action, what the app should do automatically,
and what still needs verification.

## Primary modes

| Mode | User intent | Current UX rule |
|---|---|---|
| Kiosk | Scan or manually find a product, print labels/A4 | Minimal controls, clean search input, scanner handled internally |
| Manager | Edit product data, stock, price, course, documents, queue | Explicit edit state, local autosave, automatic outbox sync, clear recovery |
| Settings | Configure 1C, warehouses, scanner, printing, data/export | Category navigation with clear save/result status |

## Interaction map

| Flow | Human action | Automated behavior | Current status | Next checks |
|---|---|---|---|---|
| Kiosk scan | Scan barcode with Urovo scanner | Search runs without filling manual input; product card opens | Implemented in `KioskFragment`; QA evidence in `_qa_phase1_2026-07-02` | Re-run broadcast scan after each scanner refactor |
| Manual kiosk search | Type article/barcode and submit | Search field clears and stays ready for next article | Implemented | Verify phone and tablet layouts |
| Return to kiosk | Tap `В киоск` from card/manager | Kiosk opens with clean focused search | Implemented and crash-hardened in `MainActivity.openKiosk` | Include in regression QA |
| A4 collection | Enable A4 mode and scan | A4 buffer is separate from product search | Preserved | Verify repeated scans and clear/remove |
| Product price edit | Enter UE or RUB price | Counterpart amount auto-calculates from current rate | Implemented | Verify with manual and 1C rate sources |
| Product edit save | Save changed product data | Local pending edit is stored, documents/outbox prepared, immediate sync scheduled | Implemented in `enqueueEditAndScheduleSync` | Verify offline persistence after force-stop |
| Sync/outbox | Wait or tap send-all | WorkManager/flush sends pending docs; failures remain local | Implemented | Add richer visible sync progress later |
| Attention recovery | Review failed docs | Show cause, next action, retry one or all | Implemented in `AttentionFragment` and `AttentionAdapter` | Create sample failed rows for visual QA |
| Manager exit | Leave manager with edits/queue | Dialog offers send, keep queue, or stay | Implemented | Verify dirty + queue combination |
| Course setup | Set manual rate or refresh from 1C | Manual rate is local override; price dialog shows source | Implemented | Add clearer persistent source badge if needed |
| Document registry | Search/create/send documents | Shared buttons/styles, send-all visible | Phase 3 token pass started | QA each document type after style pass |
| Settings | Save or sync references | Inline status/toast shows success/failure | Existing | Bring remaining settings cards to shared tokens |

## Design-system status

Shared resources now include:

- `Text.Display`, `Text.Headline`, `Text.Title`, `Text.Body`, `Text.BodySecondary`, `Text.Caps`
- `Button.Filled`, `Button.Hero`, `Button.Outlined`, `Button.DangerOutlined`
- `Card.Surface`, `Card.Tonal`, `Card.Hero`, `Card.StatusWarning`, `Card.StatusDanger`
- spacing/touch/radius tokens in `dimens.xml`

Applied in this phase:

- Attention screen header and rows
- Queue sheet
- Document registry header/actions

Still to align:

- Product card dialog layouts and bulk edit fields
- Settings category screens
- Document editor forms
- A4 preview dialog

## QA gates

Before marking the overall goal complete, collect fresh evidence for:

- kiosk scan -> product -> back to kiosk, field clean
- manual search after scan
- manager login by PIN/QR
- price edit with UE/RUB snapshots and visible rate source
- stock row edit/add
- attention screen retry-one and retry-all
- offline outbox recovery after reconnect
- A4 collect/preview/print path
- settings save paths
- document create/edit/close/reopen for all document types
- gfxinfo or Perfetto evidence for kiosk/card/document transitions
