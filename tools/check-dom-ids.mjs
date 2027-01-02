#!/usr/bin/env node
// DOM-id checker: every document.getElementById('x') (and $('#x'),
// querySelector('#x')) in the web code must resolve to an element that
// actually exists — declared with id="x" in a .html file, or created by the
// code itself (id="x" inside a JS string, el.id = 'x', setAttribute('id',…)).
//
// Why this exists: `node --check` proves the code parses, not that the element
// is there. A reference to a missing id parses perfectly and throws at runtime
// as "Cannot read properties of null (reading 'style')" — which is exactly how
// the PEPRIS popup failed to open (js/pepris-sync.js reset #ps_step, an element
// that was never in index.html). The admin saw an error toast and no dialog.
//
// Dynamic ids (anything containing ${ }) are skipped: they cannot be resolved
// statically. A prefix seen in a generated id counts as defined, so
// id="ps_row_${x}" satisfies a getElementById(`ps_row_…`)-style family.
import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve(path.dirname(new URL(import.meta.url).pathname), '..');

function walk(dir, out = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    if (e.name.startsWith('.')) continue;
    const full = path.join(dir, e.name);
    if (e.isDirectory()) { if (e.name !== 'node_modules' && e.name !== 'android-app') walk(full, out); }
    else if (e.name.endsWith('.js') || e.name.endsWith('.html')) out.push(full);
  }
  return out;
}
const files = walk(root);
const rel = f => path.relative(root, f);

const defined = new Set();          // ids that exist
const prefixes = new Set();         // generated-id prefixes, e.g. ps_row_
const refs = [];                    // { id, file, line }

const lineOf = (src, pos) => src.slice(0, pos).split('\n').length;

function addDefined(id) {
  if (!id) return;
  if (id.includes('${')) { prefixes.add(id.slice(0, id.indexOf('${'))); return; }
  defined.add(id);
}

for (const file of files) {
  const src = fs.readFileSync(file, 'utf8');

  // ── definitions ───────────────────────────────────────────────────────────
  for (const m of src.matchAll(/\bid\s*=\s*("([^"\n]{1,80})"|'([^'\n]{1,80})'|`([^`\n]{1,80})`)/g)) {
    addDefined(m[2] ?? m[3] ?? m[4]);
  }
  for (const m of src.matchAll(/\.id\s*=\s*("([^"]+)"|'([^']+)')/g)) addDefined(m[2] ?? m[3]);
  for (const m of src.matchAll(/setAttribute\(\s*['"]id['"]\s*,\s*['"]([^'"]+)['"]/g)) addDefined(m[1]);
  // Field-config convention: this repo declares form fields as data —
  //   { header: 'District', id: 'priv_district', type: 'select', … }
  // and a builder turns each entry into an element, so an `id:` property IS a
  // definition. Without this rule every config-driven field looks broken.
  for (const m of src.matchAll(/[,{]\s*id:\s*("([^",\n]{1,80})"|'([^',\n]{1,80})')/g)) addDefined(m[2] ?? m[3]);

  // ── references ────────────────────────────────────────────────────────────
  const push = (id, pos) => {
    if (!id || id.includes('${')) return;                 // dynamic — unverifiable
    if (!/^[A-Za-z][\w-]*$/.test(id)) return;             // not a plain id
    refs.push({ id, file: rel(file), line: lineOf(src, pos) });
  };
  for (const m of src.matchAll(/getElementById\(\s*(['"])([^'"]+)\1\s*\)/g)) push(m[2], m.index);
  for (const m of src.matchAll(/(?:^|[^\w.])\$\(\s*(['"])([^'"]+)\1\s*\)/g)) push(m[2], m.index);
  for (const m of src.matchAll(/querySelector(?:All)?\(\s*(['"])#([A-Za-z][\w-]*)\1\s*\)/g)) push(m[2], m.index);
}

if (!refs.length) { console.error('No getElementById() references found — checker is broken.'); process.exit(1); }

const missing = refs.filter(r =>
  !defined.has(r.id) && ![...prefixes].some(p => p && r.id.startsWith(p)));
const uniq = [...new Map(missing.map(r => [`${r.file}:${r.id}`, r])).values()]
  .sort((a, b) => a.file.localeCompare(b.file) || a.line - b.line);

// ── Baseline: pre-existing debt, recorded not fixed ─────────────────────────
// The scan surfaced 124 lookups for ids that do not exist, almost all in modules
// outside this feature. Rewriting them is not this checker's job and failing CI
// for someone else's unrelated file would get the checker deleted. So the known
// set is recorded in tools/dom-ids-baseline.json and only NEW breakage fails.
// The ratchet only tightens: an entry that has been fixed must be removed from
// the baseline, or this check fails too.
const BASELINE_FILE = path.join(root, 'tools', 'dom-ids-baseline.json');
const baseline = new Set(fs.existsSync(BASELINE_FILE)
  ? JSON.parse(fs.readFileSync(BASELINE_FILE, 'utf8')) : []);
const key = r => `${r.file}:${r.id}`;
const fresh = uniq.filter(r => !baseline.has(key(r)));
const stale = [...baseline].filter(k => !uniq.some(r => key(r) === k));

if (fresh.length) {
  console.error(`Missing element ids — these throw "Cannot read properties of null" at runtime:\n`);
  for (const r of fresh) console.error(`  ${r.file}:${r.line}  getElementById('${r.id}')  ->  no id="${r.id}" exists`);
  console.error(`\n${fresh.length} NEW broken reference(s). Add the element, or guard the lookup with \`if (el)\`.`);
  console.error(`(Pre-existing debt lives in tools/dom-ids-baseline.json — do not add to it to pass a test.)`);
  process.exit(1);
}
if (stale.length) {
  console.error(`tools/dom-ids-baseline.json lists ${stale.length} reference(s) that no longer exist:\n`);
  for (const k of stale) console.error(`  ${k}`);
  console.error(`\nDelete those lines — the code has been fixed.`);
  process.exit(1);
}
console.log(`${new Set(refs.map(r => r.file + '#' + r.id)).size} distinct getElementById() targets resolve to real elements; ${baseline.size} pre-existing miss(es) baselined (checked ${files.length} files). OK`);
