# Actions manifest — how new web options reach the app

`app-update/actions.json` (published with the website, read by the app at start and cached for offline use)
lists every option of every module. The app compares it with what it can do natively, so **a new option added
on the web shows up in the app without waiting for a new build**.

## Three kinds of option

| kind | what the app does | when to use |
|---|---|---|
| `native` | uses its own screen (the id must be in `NativeActions.kt`) | the option is coded in the app |
| `web` | shows a button **"<label> — open on web ↗"** that opens that module of the web portal **in Chrome** (the app itself never shows web pages) | a new option exists on the web and the app has no code for it yet (the default for anything new) |
| `form` | the app draws the form described in the manifest and calls the named database function | the option is one form + one database call (most "Assign / Cancel / Mark as…" style changes) — **no app build needed** |

An app that is older than an entry (for example the manifest says `native` but the app lacks the code) falls back to
"open on web" automatically, so nothing is ever missing and nothing breaks.

## What to do when you add an option to the web

1. Add one entry to the right module in `app-update/actions.json` (copy a neighbour). Use `kind: "web"` if unsure.
2. `node tools/validate-actions.mjs` — checks the file, and compares the app's native list with the manifest.
3. Push. GitHub Pages publishes the file; the app picks it up the next time it opens.
4. Later, when you code it natively: add the id to `NativeActions.kt` and change `kind` to `native` (step 2 checks they agree).

### The guard
`tools/validate-actions.mjs` also scans the web files for action-like functions (`open…Modal`, `confirm…`, `revert…`,
`renew…`, `upload…`, `import…`, `export…`, `download…`, `delete…`). Any that is not in `knownWebHandlers` or in an action's
`webHandler` is reported as **NEW WEB OPTION?** and the script exits 1. Add an action for it, or run
`node tools/validate-actions.mjs --update-baseline` if it is only a helper.
To make GitHub run this on every push, add `.github/workflows/actions-guard.yml` (a ready copy is in
`tools/actions-guard.workflow.yml.txt`; it needs a token that is allowed to change workflows).

## Entry format (full schema: `app-update/actions.schema.json`)

```json
{
  "id": "hr.assign_awaiting",          // <module>.<verb>, unique, never reused
  "label": "Assign",
  "placement": "row",                  // row = inside a record's details, toolbar = on the module screen
  "sheets": ["AwaitingPosting"],       // optional: only on these lists (HR sheet keys); empty = everywhere
  "kind": "native",                    // native | web | form
  "roles": ["admin"],                  // optional: admin, aeo, all (default: everyone who can open the module)
  "danger": false,                     // red styling
  "webRoute": "hr",                    // where "open on web" goes (default: the module's webRoute)
  "webHandler": "apOpenAssignModal",   // the web function behind it (used by the guard)
  "enabled": true                      // false hides it without deleting it
}
```

### A `form` option (works with no new app build)

```json
{
  "id": "hr.mark_verified", "label": "Mark as Verified", "placement": "row", "sheets": ["Staff"], "kind": "form",
  "form": {
    "title": "Mark as Verified",
    "fields": [
      { "key": "orderNo", "label": "Order Number", "type": "text", "required": true },
      { "key": "orderDate", "label": "Order Date", "type": "date", "required": true, "default": "{today}" },
      { "key": "remarks", "label": "Remarks", "type": "textarea" }
    ],
    "confirm": { "title": "Mark as Verified", "text": "Mark {row.name_of_teacher} as verified?", "yes": "Mark" },
    "call": {
      "type": "hr-gateway-rpc",        // hr-gateway-rpc (staff database) | supabase-rpc (main database)
      "name": "mark_staff_verified",   // the database function
      "payload": { "p_personal_no": "{row.personal_no}", "p_order_no": "{field.orderNo}", "p_order_date": "{field.orderDate}", "p_remarks": "{field.remarks}", "p_by": "{user.name}" },
      "emptyAsNull": true              // blank values are sent as null
    },
    "success": "Verified {row.name_of_teacher}."
  }
}
```

* Field types: `text`, `textarea`, `number`, `date` (YYYY-MM-DD), `select` (needs `options`).
* Placeholders: `{field.key}`, `{row.<column>}` (a column of the open record), `{user.name}`, `{today}`, `{now}`.
* The database function must return `{ "success": true/false, "message": "…" }` (or any value for plain success).
  The database still enforces who is allowed to do it — the app only draws the form.
* After a successful `form` option in Staff Statement the lists and counts refresh.

## Limits (be honest)
* `form` covers **one form + one database call**. Multi-step flows (look up a school, check a vacancy, then write two
  tables — like Transfer, Promotion, Mutual Transfer) must be coded natively; until then they stay `web`.
* Downloads and special layouts (Excel/CSV/PDF files) need native code; they stay `web` until built.
* `schemaVersion` is 1. An app ignores entries it does not understand (unknown kind / call type) instead of crashing.
