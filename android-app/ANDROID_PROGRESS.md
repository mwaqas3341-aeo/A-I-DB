# A-I-DB Android app — progress, plan and working rules

Last updated: 24 December 2026. This file is the single place that says what is done, what is in
progress, what remains, which methods are used and what was decided. **Update it in the same commit as every
Android change.**

## 1. Standing rules (from the project owner)

1. **Every module follows these rules**, not only the one being worked on.
2. **Every download and upload feature of the web portal must exist in the Android app, with the file format unchanged**
   (same layout, columns, headings, file names as the web).
3. **Every button name, label, filter and message in the native screens must match the web portal.**
4. **Any change or new module added on GitHub or Supabase must be mirrored in the Android app as soon as it is added**
   (add it to the parity table below the same day).
5. Each module is built **full native, read-only first, then writes** (forms, edits, imports, uploads).
6. Modules not yet native open the web portal directly (no dead ends).

## 2. How the app is built and shipped

| Piece | What it is |
|---|---|
| Web layer | `index.html` + `js/` served from GitHub Pages, shown inside the Android app (Capacitor). |
| Native shell | Kotlin + Jetpack Compose in `android-app/android/app/src/main/java/com/mwaqas/aidb/shell/`. |
| Per module | `data/<Module>Api.kt` (PostgREST/RPC with the user's JWT) + `<Module>ViewModel.kt` + `<Module>Screen.kt`; status set in `Modules.kt`; dispatched from `ShellApp.kt`; created in `NativeShellActivity.kt`. |
| Release | Push to `main` → GitHub Actions **Build Android APK (Gradle)** → **Publish update manifest** (`app-update/update.json`, versionCode = 100 + run number) → phones show the update banner. APK: `releases/download/apk-latest/A-I-DB.apk`. |
| Signing key | Must be backed up; losing it forces every user to reinstall. |

### Methods in use
- **Data**: native screens call the same tables/RPCs as `js/api.js`; row-level security decides what each user sees. Where the web filters an admin's own rows (e.g. Visit Planner `user_id`), the app filters too.
- **Excel files**: written natively, no library. `data/XlsxStyled.kt` (`XlsxSheet`: merged cells, fills, borders, widths, print area, dates) for official layouts; `SchoolsExport.buildXlsx/buildSimple` for tables. Layouts are ported from the web's ExcelJS/SheetJS code (`js/visit-planner-excel.js`, `js/school-export.js`).
- **Pixel-exact PDFs**: the web portal's own JS is run in a hidden WebView on the headless page **`bill-render.html`** (loads `js/inspection-allowance.js`, `js/performance.js`, html2canvas, jsPDF). `data/BillRenderer.kt` (one-shot) and `data/PerfEngine.kt` (kept open) talk to it. The PDF is therefore identical to the web's. Reuse this for any other web PDF.
- **Testing without a phone**: the headless page is run in Chromium/Playwright; Excel files are opened with openpyxl; Kotlin is checked by bracket balance and by the GitHub Actions build result (Kotlin cannot be compiled outside Actions).
- **Parity method**: read the web module's `index.html` markup and `js/*.js`, copy labels/messages exactly, port rules, then compare outputs side by side on a phone.

- **Kotlin naming rule**: in a class with `var x`, do not declare `fun setX(...)` (and for `val x`, no `fun getX()`); the compiler rejects it as a JVM signature clash. Name such functions `pickX`/`chooseX`.

### Decisions taken
- Unconverted modules open the web portal straight away; the app waits ~10 minutes for the web sign-in before applying the requested route.
- No features are added that the web does not have (e.g. no Excel export on Inspection Allowance bill history).
- Tabs/screens not native yet show "Open on web" instead of being hidden.
- Individual-mode bills save through `submit_my_inspection_allowance`; collective downloads call `mark_inspection_allowance_downloaded` (same as the web).
- Security (Dec 2026): signed-out (anon) EXECUTE revoked on public security-definer functions, except `get_login_email` and RLS helper functions (`supabase/security/2026-12-16_revoke_anon_execute.sql`; rollback = `GRANT EXECUTE … TO anon`).

## 3. Status by module

Legend: ✅ native and confirmed · 🟡 native, waiting for phone test · 🔧 in progress · ⬜ not started (opens web)

| Module | Web feature | Native status |
|---|---|---|
| Sign-in / session | CNIC + password, refresh, roles | ✅ |
| Update system | Banner, checksum, installer, notices | 🟡 (web layer; native update screens = Phase 5) |
| Dashboard | School counts, quick cards, links, news | 🟡 read-only |
| School General Data | 6 lists (SED, Outsourced, PEF, PIEMA, Private, Academies), search, detail, Export Excel | ✅ read-only + export · ⬜ edit/import/upload |
| Visit Planner | Planned / Actual months, day entries, Excel export in the web layout | ✅ read-only + export · ⬜ generate plan, edit, finalize, add actual visit, print |
| Inspection Allowance — My Bill | Details, rate, collective/individual wizard, Net Total, bill PDF, Bill History | 🟡 (bill PDF confirmed good) |
| Inspection Allowance — Performance Certificate | Months, Open/Closed, KPI table, totals, certificate PDF, preselect after bill | 🟡 |
| Inspection Allowance — Prepare Budget (TR/admin) | Tehsil/Wing/Year, Letter Recipient, Google Connection, months (up to 4), roster with deductions + fairness warning, PDF Output (cumulative/separate), Preview Budget, Confirm & Prepare Budget (saves, letter PDF, email) | 🟡 |
| Inspection Allowance — AEO Bills & Performance (TR/admin) | Tehsil / Wing, Search AEO, Download All Bills, Download All Performances, per-AEO Download Bill (cumulative / individually) and Download Performance, bulk pickers, bulk performance step-through (Skip / Cancel bulk run / Download & Next) | 🟡 |
| Fund Records (NSB / FTF) | Hub (NSB, FTF, Annual Archives); My NSB/FTF Excel (This Year, Full Workbook); Financial Year + school search + cards; account details; Start Ledger; summary; NSB quarterly income + monthly expenses; FTF monthly ledger; edits (opening balance, monthly income/expense, receipts); Recent Transactions (admin delete); admin template downloads; Annual Archives download; admin Bulk NSB/FTF Excel Import (choose file, preview, Import Now in chunks of 250, summary, archive refresh) | 🟡 · ⬜ Drive connect (Google sign-in, opens web) |
| Staff Statement (HR) | Sheet menu; Active Staff + Retirements, Resignations, Death Cases, Terminations, Contract Ended, Deleted Archive lists (read through the hr-gateway edge function, same area rules); filters District / Wing / Tehsil / Markaz (locked by user level) / EMIS Code / Keyword Search, Show 10/50/100, Apply Filter / Clear; cards Active Staff, Retiring within 1 Year (list), Schools without a Head (list), Head Teachers, Awaiting Posting, Temporary Adjustments; View Details; Staff Statement and Head Teachers List downloads | 🟡 read-only · ✅ Staff Statement + Head Teachers List downloads (column picker, vacant-seat and Temporary Duty rows, Export_<date>.csv like the web) · ✅ Download SNE (two-sheet workbook, same layout as the web) · ✅ Awaiting Posting, Temporary Duty, Transfer / Promotions / Temporary Duty / Awaiting Posting Issues history lists (read-only) · ✅ editing: Assign (Awaiting Posting; permanent and Temporary Duty), Temporary Duty Complete / Cancel, Revert to Awaiting Posting · ✅ Active Staff: Transfer, Retirement, Resignation, Termination, Death Case, End Contract · ✅ Promotion, Mutual Transfer · ⬜ the web's Excel/Print buttons on Awaiting Posting, Add Staff, Edit Record, Temporary Duty from a staff record, Renew Contract, Delete, Undo Transfer / Promotion, Revert to Active Staff (transfer, promotion, retirement…), Add Staff |
| Dispatch Register | | ⬜ (tables location to confirm) |
| Admin Panel | | ⬜ |
| Portal Tools | | ⬜ |
| My Profile / password | | ⬜ |

### Cross-cutting remaining
- One shared sign-in between native screens and the web portal (design needed: shared refresh tokens can sign users out everywhere).
- Native update screens (Phase 5), dark mode, Urdu / right-to-left screens, offline behaviour of native screens.
- Phase 6: real devices (Android 7–15), slow/dropped networks, non-administrator roles (self-test with an ordinary AEO account).
- Writes for every module that is read-only today.

## 4. Open housekeeping
- Delete Supabase edge functions `cert-recovery-scan-temp` and `hr-diag-tmp`; turn on leaked-password protection (Auth settings).
- Revoke the GitHub token that was pasted in chat; keep the signing key backed up.
- `public_schools` and a few small tables are readable by signed-out users (policy `true`) — decide whether to close.
- Phone confirmations still outstanding: in-app update install, Downloads saving, printing, Google Drive return, offline mode, PDF upload, Dashboard.

## 5. Parity checklist for each module (copy and fill in)
```
Module:
Web tabs/screens:           (names exactly as on the web)
Buttons and their labels:
Filters / search / dropdowns:
Messages and warnings:
Downloads (file names, formats):
Uploads / imports:
Roles who see it:
Supabase tables / RPCs used:
Native: read-only ☐   writes ☐   downloads ☐   uploads ☐   tested on phone ☐
```

## 6. Change log (newest first)
- 26 Dec 2026 — Public school edit adds UC name, UC no., NA, PP. Other fields stay on the web.
- 26 Dec 2026 — Visit Planner **Edit Tentative Plan**: add a school visit by day, slot and EMIS, or remove a visit; finalized plans are refused. Create/generate, holidays and finalize stay on the web (manifest still `web`).
- 26 Dec 2026 — Admin **Manage School Categories** (General Lists, part 1): add and on/off. Rename, order, delete and staff designations stay on the web (manifest still `web`).
- 26 Dec 2026 — Admin **Manage Dashboard Cards**: edit title, description, order, active. Add, delete, icon, colour, action and visibility scope stay on the web (manifest still `web`).
- 26 Dec 2026 — Admin **Manage Portal Tools** (add visible to everyone, edit, delete). Decision: keep building; phone testing is one phase after building, listed under `testing` in `app-update/actions.json`.
- 26 Dec 2026 — Admin **Manage Links and Apps** in the side menu: add (visible to everyone), edit name/URL, delete. Visibility scope stays on the web (manifest still `web`). Phone test pending.
- 26 Dec 2026 — Visit Planner actual visits, part 4: **Other Duty** takes an optional EMIS code (database checks it). Phone test pending.
- 26 Dec 2026 — Visit Planner actual visits, part 3: native **school visit** entry by EMIS and visit type (database trigger checks jurisdiction, holidays, duplicates). School pick lists, editing and Other Duty with a school stay on the web. Phone test pending.
- 26 Dec 2026 — Visit Planner actual visits, part 2: native **Remove an actual entry** with confirmation. School visits and editing stay on the web. Build and phone test pending.
- 26 Dec 2026 — Visit Planner actual visits, part 1: native **On Leave** and **Other Duty** (no school) entry from a month page, with the web's date, holiday and leave checks. School visits, edit and delete stay on the web (manifest still `web`).
- 26 Dec 2026 — School General Data editing, part 1: public schools (SED, Outsourced) can edit address, latitude, longitude from the detail page. Other fields, certificates, private/PEF/PIEMA and add school stay on the web (manifest still `web`). Build and phone test pending.
- 25 Dec 2026 — Manifest correction: removed `inspection.upload_certificate`. The web has no such button; `cert-upload.js` is the picture/PDF upload inside the public and private school edit forms, so it is part of School General Data edit.
- 25 Dec 2026 — Import Staff, part 2: native read-only **Check Import File (no saving)** (admin; template headers, new/existing/problem counts). Saving, column mapping, date review still web-only. Build and phone test pending.
- 25 Dec 2026 — Import Staff, part 1: native **Download Excel Template** (admin; same headers, sheet and file name as the web). Upload, column mapping, review and confirm are still web-only. Build and phone test pending.
- 25 Dec 2026 — Awaiting Posting **Excel** and **Print** native (same file name and columns as the web). Manifest `hr.awaiting_excel_print` native. Build and phone test pending.
- 24 Dec 2026 — **Add New Staff and Edit Record** native (one full form like the web: school/EMIS lookup, personal, posting incl. Staff Category, Designation, Designation Group and Adjusted Against seat with the full-seat warning, employment incl. regularization / contract with auto Expected End Date, qualification and contact; live duplicate checks for Personal No., CNIC and IBAN; same validation messages; AEO designation needs no EMIS and the area is typed by hand; saves through the same add/update path as the web and logs the create/update event). Manifest `hr.add_staff`, `hr.edit_record` native. Dates are typed as YYYY-MM-DD.
- 24 Dec 2026 — **Temporary Duty from an Active Staff record** native (school search by name / 7+ digit EMIS, optional order number and date, start date required, optional end date and remarks; same `create_temporary_duty` function and confirmation as the web). Manifest `hr.td_from_staff` native.
- 24 Dec 2026 — Staff Statement editing, next slice (manifest order): **Delete** (Admin only, Active Staff record: archives it, logs a delete event), **Renew Contract** (Contract Ended list: restore to the original school or search another school by name / 7+ digit EMIS, order number, new end date; back to Active Staff, event contract_renewed) and **Undo / Revert** (Retirements, Resignations, Death Cases, Terminations, Deleted Archive: back to Active Staff; Transfer History: Undo Transfer incl. Mutual Transfer; Promotions History: Undo Promotion; non-admins only within 24 hours, same message as the web). Manifest: `hr.delete_row`, `hr.renew_contract`, `hr.undo_revert` now native. Transfer / Promotions history rows carry the event id (`_row`).
- 22 Dec 2026 — Web changes mirrored: **Transfer In** native in Staff Statement (button next to Head Teachers List; find the employee by Personal No. in any area through `staff_by_personal_no_privileged`, then new school EMIS, notification no., joining date; saved by `staff_transfer_in_privileged` through hr-gateway, which allows only a school inside the user's own area, checks the vacant seat, closes an open Awaiting Posting entry and writes a transfer event marked transfer-in). Awaiting Posting now has the **Previous EMIS** column (list, details, `SCHOOL EMIS CODE` field) like the web. Manifest: `hr.transfer_in` (native) added; `openTransferInModal` listed. AEO staff need no EMIS: Add Staff / Edit Record still open the web form (kind web), where EMIS is now optional for an AEO and the area is typed by hand. Build result to be confirmed from GitHub Actions.
- 21 Dec 2026 — My Profile native with editing: Personal No., Full Name, CNIC (login ID, 13 digits), Email, Designation; jurisdiction read-only. Same checks and messages as the web; a changed CNIC goes through the same admin function (hyper-action updateCnic) so the sign-in account stays in step, then the saved row is read back to prove it changed. The web has no password-change screen, so none was added; the manifest entry for it was removed.
- 20 Dec 2026 — The app is now native from the first screen: the native shell is the launcher (the old web shell is no longer an entry point and its aidb://oauth link is removed). Every "open on web" (menu entry, manifest option, full portal, Fund Drive connect) opens Chrome on the web portal at #route (default browser if Chrome is missing); the app stays open. Users sign in once natively after this update. Still inside the app but not shown as web pages: the hidden page that draws Inspection Allowance PDFs (bill, certificate, budget letter) with the portal's own code — replacing it with native PDF drawing is the last step to remove the web files from the app.
- 20 Dec 2026 — Actions manifest: `app-update/actions.json` (+ schema, `tools/validate-actions.mjs`, `NativeActions.kt`, doc `ACTIONS_MANIFEST.md`). New web options now appear in the app without a build: as "open on web" buttons (kind web) or as app-drawn forms that call a database function (kind form). The app reads the manifest from the website at start and caches it. Every module screen has a collapsed "More options on the web portal" strip; Staff Statement shows per-record and per-list options. The guard script flags web functions that are not in the manifest.
- 20 Dec 2026 — Staff Statement editing, slice 3: Promotion (new designation, BPS, target school, notification, dates; Promotion form designations as the live web form) and Mutual Transfer (find same-BPS employees at the other school, pick one, one database step swaps both, both events recorded). Transfer corrected to the live web form (typed YYYY-MM-DD date stored as typed, live confirmation wording). The Promotion form omits the PPS box because the web's promotion function never saves it.
- 20 Dec 2026 — Editing, second slice (Staff Statement, Active Staff): open a person and use Transfer (destination EMIS looked up and shown, notification no., joining date; the database checks the vacant seat for the grade, then updates the posting and writes the history event), Retirement, Resignation, Termination, Death Case (notification no. required for retirement, termination and death) and End Contract (Contract staff only). Same steps, same stored date style (12-May-2026), same messages as the web's executeTransfer / executeStaffAction / endStaffContract. Dates are typed as YYYY-MM-DD.
- 20 Dec 2026 — Editing, first slice (Staff Statement): open a record in Awaiting Posting / Temporary Duty / Awaiting Posting Issues and use Assign (order type, school search by name or 7+ digit EMIS, order number and date, Temporary Duty dates), Complete, Cancel, Revert to Awaiting Posting. Each is the same database function the web calls through hr-gateway (assign_awaiting_staff_to_school, create_temporary_duty, complete_ / cancel_temporary_duty, revert_awaiting_posting_assignment), with the web's confirmation questions and messages. Dates are typed as YYYY-MM-DD. Changes are checked by the database, so a user without rights gets the database's own refusal message.
- 20 Dec 2026 — Links: Important Links, Official Apps and Apps by Our Team AEOs now live only in the side menu, each section collapsed until tapped (removed from the Dashboard screen). Every external link (menu links, Quick access cards, Fund Drive files) opens in the phone's default web browser through `ExternalLinks.open` (browser selector intent), never inside the app; only http(s) addresses are opened.
- 19 Dec 2026 — Staff Statement: native Awaiting Posting, Temporary Duty, Transfer History, Promotions History, Temporary Duty History and Awaiting Posting Issues lists (read-only), with the web's filters, row order, headers and View Details; the Awaiting Posting and Temporary Adjustments cards now open their lists. `data/HrSheets.kt` ports the web's row builders and was checked against the web's own functions (all rows, columns and ordering identical on random data). Assign, revert, extend/complete Temporary Duty and every other write are still to do, as are the web's Excel / Print buttons on Awaiting Posting.
- 19 Dec 2026 — Staff Statement: native Download SNE (confirmation message, then SNE_Summary_<date>.xlsx with Teaching and Non Teaching sheets). `data/SneReport.kt` ports the web's getSneSummary pivot and sheet layout and writes the workbook; checked against the web's own code and SheetJS output (every cell, merged range and column width identical, including a scope with an empty sheet).
- 19 Dec 2026 — Staff Statement downloads: Staff Statement and Head Teachers List with the web's column picker (choice remembered), vacant-seat rows and Temporary Duty remarks (`data/HrExtras.kt`, a direct port of the web's getStaffStatementExtras, checked against the web code on 400 random cases with identical output), same row order, saved as Export_<date>.csv exactly like the web (the web's Excel export is not implemented, so it falls back to this CSV). Download SNE still to do.
- 19 Dec 2026 — Staff Statement (HR) native, read-only first: `data/HrApi.kt` (hr-gateway client, staff column map from the web's STAFF_COL_MAP, area filter, filter-lock levels, date rules) and `HrScreen.kt`. Not yet native: the three downloads (they need the web's vacant-seat and Temporary Duty extras), Awaiting Posting, Temporary Duty and history sheets, and every write.
- 19 Dec 2026 — Fund Records: native admin Bulk NSB/FTF Excel Import (file picker, own .xlsx/.csv reader `data/FundImport.kt` tested on real files, same column matching and messages as the web, chunks of 250 through fund_bulk_import_nsb/ftf, summary, workbook and archive refresh). Old .xls files are not read (message tells the user to save as .xlsx). Google Drive connect still opens the web page.
- 19 Dec 2026 — Build fix: runs 23–26 failed with "Platform declaration clash" (a `var tehsil` and a `fun setTehsil` in the same class share one JVM name). Renamed the functions (pickTehsil, pickWing, pickYearValue, pickArchiveType). Rule: never name a function `setX`/`getX` when the class has a property `x`.
- 18 Dec 2026 — Fund Records native (read, edits, workbook and archive downloads, templates). Adds OkHttp (PATCH requests) and binary downloads.
- 17 Dec 2026 — Inspection Allowance AEO Bills & Performance tab (all web actions; bill and certificate PDFs through the hidden web page with the target AEO's profile).
- 17 Dec 2026 — Inspection Allowance Prepare Budget tab (letter PDF from the web's budget-preparation.js via bill-render.html `bpNative`; emailing through the `send-budget-pdf` edge function with the user's token).
- 17 Dec 2026 — Inspection Allowance Performance Certificate tab; bill-render.html extended (`perfNative`).
- 16 Dec 2026 — Inspection Allowance My Bill rebuilt to match the web; bill PDF via hidden page; Visit Planner Excel in the web layout; security migration applied.
- 15 Dec 2026 — School General Data lists + Export Excel; Visit Planner (read-only); Inspection Allowance read-only; modules open web directly.
- 23 Dec 2026 — Private School Reports: new web module (js/private-reg-report.js) and its native screen PrivateReportScreen.kt (same labels, checklist rules, Word .doc and popup; Print / Save PDF). Drafts are kept per device. Awaiting phone test.
- 23 Dec 2026 — Private School Reports: jurisdiction filter with choose-or-type school name, any number of visits with remarks, building map question removed (web and native).
- 23 Dec 2026 — Private School Reports added to app-update/actions.json (two native actions); spacing under the documents table fixed (web and native). Sample New and Renewal documents checked.
