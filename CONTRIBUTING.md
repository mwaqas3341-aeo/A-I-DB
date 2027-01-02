# Contributing to A-I-DB

Thanks for helping build A-I-DB. This repo holds:

- **Web portal** — a static single-page app (`index.html` + `js/*.js`) that talks
  to Supabase directly. It keeps the old Google Apps Script call surface
  (`google.script.run.<action>(...)`) via a Proxy shim in `js/api.js`, so page
  code never had to be rewritten when the backend moved.
- **Supabase assets** — SQL migrations/RLS under `supabase/`, Edge Functions
  under `supabase/functions/`.
- **Android shell** — Capacitor-based native wrapper in `android-app/`.
- **Automation** — enrolment sync (`scripts/sync_enrolment.py`), app-update
  manifest (`app-update/`), GitHub workflows (`.github/workflows/`).

## Development setup

No build step is required for the web portal — it is plain classic scripts.
Repo-level checks need only Node 18+:

```bash
npm test          # runs everything below
npm run validate:actions   # app-update/actions.json ↔ NativeActions.kt agreement
npm run check:syntax        # node --check every web JS file
npm run check:actions       # every google.script.run.<action>() has an apiCall() case
npm run check:ids           # every getElementById() target exists in the markup
npm run test:escaping       # escHtml()/jsAttr() regression tests
```

`check:ids` exists because `node --check` only proves the code *parses*. A lookup
for an id that no element carries parses fine and throws at runtime as
`Cannot read properties of null (reading 'style')` — the PEPRIS popup failed this
way, showing an error toast and never opening. Pre-existing misses are recorded in
`tools/dom-ids-baseline.json`; add to that file only when you have *fixed* one
(delete its line), never to make a failing check pass.

## The API action contract (important)

All page code calls the backend through the shim:

```js
google.script.run
  .withSuccessHandler(res => { ... })
  .withFailureHandler(err => { ... })
  .someAction(payload);
```

The shim forwards this to `apiCall('someAction', payload)` in `js/api.js`,
which dispatches on a big `switch`. **Every action invoked anywhere in the
web app must have a `case 'someAction':` there**, or it will resolve to
`{ success: false, message: 'Unknown API action: ...' }` at runtime.

`npm run check:actions` enforces this mechanically — run it (or just
`npm test`) before committing.

### Response contract

`apiCall()` *resolves* with a result object instead of rejecting:

- Success: `{ success: true, ...data }` (shape per action).
- Handled failure: `{ success: false, message: '...' }`.
- Unknown action: `{ success: false, message: 'Unknown API action: ...' }`.

Consequences for callers:

- `withFailureHandler` only fires when `apiCall` itself **throws** (e.g. a
  network crash inside the shim) — *not* for handled failures.
- Success handlers should always check `res.success` / `res.error` before
  using the payload.

## Code style

- Classic browser scripts, no framework, no bundler. Keep new files in the
  same global-function style unless refactoring deliberately.
- **Escape everything you interpolate into HTML.**
  - Display text → `escHtml()` (`js/core.js`).
  - Values inside inline handler arguments, e.g.
    `onclick="editUser('${...}')"`, → `jsAttr()` (`js/core.js`) — plain
    `escHtml` is *not* safe there because entity decoding happens before the
    JS string is parsed.
- Don't log user PII (names, CNICs, phone numbers, raw row payloads) to the
  console.
- Service-worker cache name in `sw.js` must be bumped (`aidb-shell-vN`) when
  shell semantics change.

## Android app

See `android-app/ANDROID_PROGRESS.md` for build/parity rules. Release builds
require the `KEYSTORE_FILE` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` /
`KEY_PASSWORD` environment variables — Gradle fails the release build
without them (debug-signed release APKs are not accepted).

## Pull requests

1. Branch from `main`.
2. Make the change; add/update checks when you touch the action surface or
   escaping helpers.
3. `npm test` must pass (CI runs the same suite).
