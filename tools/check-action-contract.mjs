#!/usr/bin/env node
// Action-contract checker: every google.script.run.<action>() invoked in
// the web app MUST have a matching `case '<action>':` in apiCall() in
// js/api.js — otherwise the call resolves to {success:false, message:
// "Unknown API action"} at runtime (exactly how generateExport and the
// two HR Excel exports silently broke).
//
// Parsing strategy: plain regex scans produce false positives from
// withSuccessHandler/withFailureHandler chaining, so we walk each
// google.script.run chain with balanced, string-aware parentheses and
// take the FINAL top-level call of the chain as the action.
import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve(path.dirname(new URL(import.meta.url).pathname), '..');
const API_FILE = path.join(root, 'js/api.js');
const HANDLER_METHODS = new Set(['withSuccessHandler', 'withFailureHandler']);

// 1. Actions handled by apiCall()
const apiSrc = fs.readFileSync(API_FILE, 'utf8');
const handled = new Set();
const caseRe = /case\s+'([^']+)'\s*:/g;
let m;
while ((m = caseRe.exec(apiSrc)) !== null) handled.add(m[1]);
if (!handled.size) { console.error('No case labels found in js/api.js — checker is broken.'); process.exit(1); }

// 2. Invoked actions across the web code
function walk(dir, out = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    if (e.name.startsWith('.')) continue;
    const full = path.join(dir, e.name);
    if (e.isDirectory()) { if (e.name !== 'node_modules' && e.name !== 'android-app') walk(full, out); }
    else if (e.name.endsWith('.js') || e.name.endsWith('.html')) out.push(full);
  }
  return out;
}

// Skip a string literal starting at src[i] (quote char), return index of closing quote.
function skipString(src, i) {
  const q = src[i];
  i++;
  while (i < src.length) {
    if (src[i] === '\\') { i += 2; continue; }
    if (src[i] === q) return i;
    i++;
  }
  return i;
}

// Skip a balanced parenthesized group starting at src[i] === '('.
function skipGroup(src, i) {
  let depth = 0;
  while (i < src.length) {
    const c = src[i];
    if (c === '"' || c === "'" || c === '`') { i = skipString(src, i) + 1; continue; }
    if (c === '(') depth++;
    else if (c === ')') { depth--; if (depth === 0) return i; }
    i++;
  }
  return -1; // unbalanced — malformed source
}

const invoked = new Map(); // action -> [file:line]
const CHAIN_HEAD = 'google.script.run';

// Compute the character ranges covered by /* ... */ block comments (a
// simple balanced scan — good enough to skip license headers and doc
// blocks; we deliberately do NOT try to be string-aware here, a string
// containing a literal "/*" would just cause a false negative, which is
// the safe direction for this checker).
function blockCommentRanges(src) {
  const ranges = [];
  for (let i = 0; i < src.length; i++) {
    if (src[i] === '/' && src[i + 1] === '*') {
      const end = src.indexOf('*/', i + 2);
      ranges.push([i, end === -1 ? src.length : end + 1]);
      i = (end === -1 ? src.length : end + 1) - 1;
    }
  }
  return ranges;
}

// True if the occurrence at src[start] sits inside a // line comment or
// a /* */ block comment. (Handles doc examples like google.script.run.<action>()
// so they are not treated as real invocations.)
function inComment(src, start, blockRanges) {
  for (const [a, b] of blockRanges) if (start >= a && start < b) return true;
  const lineStart = src.lastIndexOf('\n', start) + 1;
  return src.slice(lineStart, start).includes('//');
}

for (const file of walk(root)) {
  const rel = path.relative(root, file);
  const src = fs.readFileSync(file, 'utf8');
  const blockRanges = blockCommentRanges(src);
  let idx = 0;
  for (;;) {
    const start = src.indexOf(CHAIN_HEAD, idx);
    if (start === -1) break;
    idx = start + CHAIN_HEAD.length;
    if (inComment(src, start, blockRanges)) continue;

    // Walk the chain: .method(...) repeatedly until the next non-space
    // char is not a '.'. The final call is the action.
    let pos = idx;
    let lastCall = null;
    let lastCallLine = -1;
    for (;;) {
      // skip whitespace
      while (pos < src.length && /\s/.test(src[pos])) pos++;
      if (src[pos] !== '.') break;
      pos++;
      while (pos < src.length && /\s/.test(src[pos])) pos++;
      const idMatch = /^[A-Za-z_$][\w$]*/.exec(src.slice(pos));
      if (!idMatch) break;
      const method = idMatch[0];
      pos += method.length;
      while (pos < src.length && /\s/.test(src[pos])) pos++;
      if (src[pos] !== '(') { break; } // property access, not a call
      const close = skipGroup(src, pos);
      if (close === -1) break;
      if (!HANDLER_METHODS.has(method)) { lastCall = method; lastCallLine = src.slice(0, pos).split('\n').length; }
      pos = close + 1;
    }
    if (lastCall && !HANDLER_METHODS.has(lastCall)) {
      const key = `${rel}:${lastCallLine}`;
      if (!invoked.has(lastCall)) invoked.set(lastCall, []);
      invoked.get(lastCall).push(key);
    }
  }
}

// 3. Compare
const missing = [...invoked.keys()].filter(a => !handled.has(a)).sort();
if (missing.length) {
  console.error(`\nAction-contract violations (${missing.length}):`);
  for (const action of missing) {
    console.error(`  MISSING case '${action}' in js/api.js — invoked at ${(invoked.get(action) || []).join(', ')}`);
  }
  process.exit(1);
}
console.log(`apiCall() handles ${handled.size} actions; web code invokes ${invoked.size} distinct actions — all covered. OK`);
