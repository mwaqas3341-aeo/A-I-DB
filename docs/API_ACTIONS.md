# API Action Contract (`apiCall` + `google.script.run` shim)

## How calls flow

```
page code                     js/api.js                     backend
google.script.run             Proxy get(target, prop)       Supabase (supabase-js)
  .withSuccessHandler(fn)  →  apiCall(prop, payload)     →  RPCs / table reads /
  .withFailureHandler(fn)     .then(onSuccess)               hr-gateway Edge Function
  .someAction(payload)        .catch(onFailure)              (8 HR tables)
```

- `withSuccessHandler`/`withFailureHandler` return the same handler, so chains
  can be built in any order.
- If `someAction(...)` is called with **0 args**, `payload` is `undefined`;
  **1 arg**, `payload` is that value; **2+ args**, `payload` is an **array** of
  the arguments (e.g. `generateExport(headers, rows, 'csv', name)` →
  `payload = [headers, rows, 'csv', name]`).

## Dispatch rules (inside `apiCall`)

1. Look up `case '<action>':` in the big switch.
2. Most cases accept both array-position payloads (legacy, from the multi-arg
   shim form) and object payloads (`{ cnic, password }` etc.) — see the
   `Array.isArray(payload) ? payload[0] : payload?.x` idiom.
3. HR-privileged actions (8 tables + 14 RPCs) route through the `hr-gateway`
   Edge Function; the `_db()` helper emulates a Supabase-like chain and is
   evaluated **client-side** against gateway responses.

## Result contract

`apiCall` resolves with an object in every handled path:

| Situation | Resolves with |
|---|---|
| success | `{ success: true, ... }` (per-action fields) |
| handled failure | `{ success: false, message: '…' }` |
| unknown action | `{ success: false, message: 'Unknown API action: "…"' }` |
| thrown error (network/crash) | rejects → `withFailureHandler(err)` |

**So `withFailureHandler` almost never fires.** Callers must treat the
success handler as receiving *either* shape and check `res.success` /
`res.error` first:

```js
google.script.run
  .withSuccessHandler(res => {
    if (!res.success) { showToast(res.message || 'Failed'); return; }
    // ...use res.rows / res.data
  })
  .withFailureHandler(err => showToast(err.message))
  .someAction(payload);
```

## Export actions (client-side, no backend)

| Action | Args (as payload array) | Returns |
|---|---|---|
| `generateExport` | `[headers, rows, type, baseName]` — rows are objects keyed by header | `{ success, base64, mimeType, filename }` or `{ success: false, error }` |
| `exportActiveStaffToExcel` | `[rows, exportCols, userPayload]` — cols list drives order | `{ success, base64, … }` (xlsx; caller only uses `res.base64`) |
| `exportHeadTeachersToExcel` | `[rows, exportCols, userPayload]` | same |

`type` is `'csv' | 'xlsx' | 'pdf'`. CSV is RFC 4180-quoted with a UTF-8 BOM;
xlsx uses SheetJS (`XLSX` global); pdf uses jsPDF (landscape A4, plain table).
`doExport()` in `js/core.js` decodes `res.base64` → Blob → download.

## Guardrail

`tools/check-action-contract.mjs` (run by `npm test` and CI) walks every
`google.script.run` chain in the repo and fails if the final action has no
`case` in `apiCall`. Avoid naming real-looking actions inside comments —
use `google.script.run.<action>()` in docs.
