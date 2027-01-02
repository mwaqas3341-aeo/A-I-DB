#!/usr/bin/env node
// Compile-checks every web-facing .js/.mjs file in the repo (root, js/,
// tools/, scripts/ …). The web app is plain classic scripts with no
// bundler/transpiler, so CI runs `node --check` on each file — this
// catches syntax errors before they ship to users.
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';

const root = path.resolve(path.dirname(new URL(import.meta.url).pathname), '..');
const SKIP_DIRS = new Set(['.git', 'node_modules', 'android-app', '__pycache__', '.sync-state']);

function walk(dir, out = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.isDirectory()) { if (!SKIP_DIRS.has(entry.name)) walk(path.join(dir, entry.name), out); }
    else if (entry.name.endsWith('.js') || entry.name.endsWith('.mjs')) out.push(path.join(dir, entry.name));
  }
  return out;
}

const files = walk(root);
let failed = 0;
for (const file of files) {
  const rel = path.relative(root, file);
  try {
    execFileSync(process.execPath, ['--check', file], { stdio: 'pipe' });
    console.log(`OK   ${rel}`);
  } catch (e) {
    console.error(`FAIL ${rel}: ${(e.stderr?.toString() || e.message).trim().split('\n').slice(0, 4).join(' | ')}`);
    failed++;
  }
}
console.log(`\nChecked ${files.length} JS files.`);
process.exit(failed ? 1 : 0);
