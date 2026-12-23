#!/usr/bin/env node
// Validates app-update/actions.json and guards against web options the app does not know about.
//   node tools/validate-actions.mjs                    check everything (exit 1 on a problem)
//   node tools/validate-actions.mjs --update-baseline  accept the web's current functions as already known
//   node tools/validate-actions.mjs --report           also print what is still web-only (to build natively next)
import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve(path.dirname(new URL(import.meta.url).pathname), '..');
const manifestPath = path.join(root, 'app-update/actions.json');
const registryPath = path.join(root, 'android-app/android/app/src/main/java/com/mwaqas/aidb/shell/NativeActions.kt');
const args = new Set(process.argv.slice(2));
const errors = [];
const warnings = [];
const err = (m) => errors.push(m);

const MODULES = ['school-data', 'visit-planner', 'inspection', 'fund', 'hr', 'tools', 'profile', 'admin', 'private-reg-report'];
const KINDS = ['native', 'web', 'form'];
const PLACEMENTS = ['toolbar', 'row'];
const FIELD_TYPES = ['text', 'textarea', 'number', 'date', 'select'];
const CALLS = ['hr-gateway-rpc', 'supabase-rpc'];
const ROLES = ['admin', 'aeo', 'all'];

let manifest;
try { manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8')); } catch (e) { console.error('actions.json is not valid JSON: ' + e.message); process.exit(1); }
if (manifest.schemaVersion !== 1) err('schemaVersion must be 1');
if (!Array.isArray(manifest.modules)) err('modules must be a list');

const ids = new Set();
const nativeIds = new Set();
const handlers = new Set();
const webOnly = [];

function checkPlaceholders(text, fieldKeys, where) {
  for (const m of String(text).matchAll(/\{([A-Za-z0-9_.]+)\}/g)) {
    const name = m[1];
    if (name.startsWith('field.')) { if (!fieldKeys.has(name.slice(6))) err(`${where}: {${name}} is not a field of this form`); }
    else if (name.startsWith('row.')) { /* any column of the record */ }
    else if (!['user.name', 'today', 'now'].includes(name)) err(`${where}: unknown placeholder {${name}}`);
  }
}
function walkStrings(v, fn) {
  if (typeof v === 'string') fn(v);
  else if (Array.isArray(v)) v.forEach((x) => walkStrings(x, fn));
  else if (v && typeof v === 'object') Object.values(v).forEach((x) => walkStrings(x, fn));
}

for (const mod of manifest.modules || []) {
  if (!MODULES.includes(mod.id)) err(`module "${mod.id}" is not an app module (${MODULES.join(', ')})`);
  for (const a of mod.actions || []) {
    const w = `action ${a.id}`;
    if (!/^[a-z-]+\.[a-z_]+$/.test(a.id || '')) err(`${w}: id must look like module.verb`);
    if (!String(a.id).startsWith(mod.id + '.')) err(`${w}: id must start with "${mod.id}."`);
    if (ids.has(a.id)) err(`${w}: duplicate id`);
    ids.add(a.id);
    if (!a.label) err(`${w}: label is required`);
    if (!PLACEMENTS.includes(a.placement)) err(`${w}: placement must be ${PLACEMENTS.join(' or ')}`);
    if (!KINDS.includes(a.kind)) err(`${w}: kind must be ${KINDS.join(', ')}`);
    for (const r of a.roles || []) if (!ROLES.includes(r)) err(`${w}: unknown role ${r}`);
    if (a.webHandler) handlers.add(a.webHandler);
    if (a.kind === 'native') nativeIds.add(a.id);
    if (a.kind === 'web' && a.enabled !== false) webOnly.push(a);
    if (a.kind === 'form') {
      const f = a.form;
      if (!f) { err(`${w}: kind form needs a "form" block`); continue; }
      const keys = new Set();
      for (const fld of f.fields || []) {
        if (!/^[a-z][a-zA-Z0-9_]*$/.test(fld.key || '')) err(`${w}: bad field key "${fld.key}"`);
        if (keys.has(fld.key)) err(`${w}: duplicate field ${fld.key}`);
        keys.add(fld.key);
        if (!FIELD_TYPES.includes(fld.type)) err(`${w}: field ${fld.key} has unknown type`);
        if (fld.type === 'select' && !(fld.options && fld.options.length)) err(`${w}: select field ${fld.key} needs options`);
      }
      if (!f.call || !CALLS.includes(f.call.type)) err(`${w}: call.type must be ${CALLS.join(' or ')}`);
      else if (!f.call.name || !/^[a-z_][a-z0-9_]*$/.test(f.call.name)) err(`${w}: call.name must be a database function name`);
      if (!f.call || typeof f.call.payload !== 'object') err(`${w}: call.payload must be an object`);
      walkStrings(f.call && f.call.payload, (s) => checkPlaceholders(s, keys, w));
      if (f.confirm) walkStrings(f.confirm, (s) => checkPlaceholders(s, keys, w));
      if (f.success) checkPlaceholders(f.success, keys, w);
    }
  }
}

// the app's own list of natively coded actions must agree with the manifest
if (fs.existsSync(registryPath)) {
  const code = fs.readFileSync(registryPath, 'utf8');
  const block = code.split('// BEGIN-IDS')[1]?.split('// END-IDS')[0] || '';
  const inApp = new Set([...block.matchAll(/"([a-z-]+\.[a-z_]+)"/g)].map((m) => m[1]));
  for (const id of nativeIds) if (!inApp.has(id)) err(`${id} is "native" in the manifest but missing from NativeActions.kt`);
  for (const id of inApp) if (!nativeIds.has(id)) err(`${id} is in NativeActions.kt but not "native" in the manifest`);
} else warnings.push('NativeActions.kt not found - skipped the app/manifest agreement check');

// guard: web functions that look like user options but are not accounted for
const WEB_FILES = ['hr_view.js', 'staffform.js', 'awaiting-posting.js', 'temporary-duty.js', 'fund.js', 'inspection-allowance.js', 'visit-planner.js',
  'visit-planner-actual.js', 'admin.js', 'profile.js', 'schools-import.js', 'hr-staff-import.js', 'seat-management.js', 'cert-upload.js', 'public_schools.js', 'private_schools.js', 'budget-preparation.js'];
const LOOKS_LIKE_ACTION = /^(open\w*(Modal|Wizard|Form)|confirm[A-Z]\w*|revert[A-Z]\w*|renew[A-Z]\w*|td(Complete|Cancel|Assign)\w*|ap(Open|Confirm)\w+|delete[A-Z]\w*|upload[A-Z]\w*|import[A-Z]\w*|download[A-Z]\w*|export[A-Z]\w*)$/;
const seen = new Set();
for (const f of WEB_FILES) {
  const p = path.join(root, 'js', f);
  if (!fs.existsSync(p)) continue;
  const src = fs.readFileSync(p, 'utf8');
  for (const m of src.matchAll(/^(?:async\s+)?function\s+([A-Za-z0-9_]+)|^window\.([A-Za-z0-9_]+)\s*=\s*(?:async\s*)?function/gm)) {
    const name = m[1] || m[2];
    if (LOOKS_LIKE_ACTION.test(name)) seen.add(name);
  }
}
if (args.has('--update-baseline')) {
  manifest.knownWebHandlers = [...seen].sort();
  fs.writeFileSync(manifestPath, JSON.stringify(manifest, null, 2) + '\n');
  console.log(`Baseline updated: ${seen.size} web functions marked as known.`);
} else {
  const known = new Set([...(manifest.knownWebHandlers || []), ...handlers]);
  const fresh = [...seen].filter((n) => !known.has(n)).sort();
  for (const n of fresh) err(`NEW WEB OPTION? function ${n}() exists on the web but is not in the actions manifest. Add an action (kind "web" is enough to show it in the app) or run --update-baseline if it is only a helper.`);
}

if (args.has('--report')) {
  console.log('\nStill web-only (shown in the app as "Open on web"):');
  for (const a of webOnly) console.log(`  ${a.id}  —  ${a.label}`);
}
for (const w of warnings) console.log('warning: ' + w);
if (errors.length) { console.error('\n' + errors.map((e) => 'ERROR: ' + e).join('\n')); process.exit(1); }
console.log(`actions.json OK — ${ids.size} actions (${nativeIds.size} native, ${webOnly.length} web-only).`);
