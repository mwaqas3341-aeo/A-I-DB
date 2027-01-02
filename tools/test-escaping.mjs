#!/usr/bin/env node
// Regression tests for the HTML-escaping helpers in js/core.js:
//   escHtml() — display text escaping (must cover quotes)
//   jsAttr()  — values embedded in single-quoted JS strings inside
//               double-quoted event-handler attributes
// The definitions are extracted from the source file (the web app has no
// module system), evaluated in a sandbox, and probed with hostile inputs.
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

const root = path.resolve(path.dirname(new URL(import.meta.url).pathname), '..');
const src = fs.readFileSync(path.join(root, 'js/core.js'), 'utf8');

function extract(name) {
  // helpers are declared either as `function name(...)` or `window.name = function (...)`
  let start = src.indexOf(`function ${name}(`);
  let braceFrom = start === -1 ? -1 : src.indexOf('{', start);
  const asWindow = src.indexOf(`window.${name} = function(`) !== -1 || src.indexOf(`window.${name} = function (`) !== -1;
  if (asWindow) {
    start = src.indexOf(`window.${name}`);
    braceFrom = src.indexOf('{', src.indexOf('function', start));
  }
  if (start === -1 || braceFrom === -1) throw new Error(`function ${name} not found in js/core.js`);
  // brace-match from the first '{' after the signature
  let i = braceFrom, depth = 0;
  for (; i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}') { depth--; if (depth === 0) break; }
  }
  let body = src.slice(start, i + 1);
  if (asWindow) body += `\nwindow.__out_${name} = window.${name};`;
  return body;
}

const sandbox = { window: {} };
vm.createContext(sandbox);
vm.runInContext(`${extract('escHtml')}\n${extract('jsAttr')}`, sandbox);
const { escHtml } = sandbox;
const jsAttr = sandbox.window.__out_jsAttr;
if (typeof escHtml !== 'function' || typeof jsAttr !== 'function') {
  console.error('Could not evaluate escHtml/jsAttr from js/core.js');
  process.exit(1);
}

const cases = [
  // [description, fn, input, expected]
  ['escHtml strips script tags', escHtml, '<script>', '&lt;script&gt;'],
  ['escHtml escapes ampersand first', escHtml, '&amp;', '&amp;amp;'],
  ['escHtml escapes double quote', escHtml, 'a"b', 'a&quot;b'],
  ['escHtml escapes single quote', escHtml, "a'b", 'a&#39;b'],
  ['escHtml handles null', escHtml, null, ''],
  ['escHtml handles numbers', escHtml, 42, '42'],
  ['jsAttr neutralizes single quote', jsAttr, "x'); alert(1); ('", "x\\'); alert(1); (\\'"],
  ['jsAttr escapes backslash first', jsAttr, "a\\", 'a\\\\'],
  ['jsAttr neutralizes double quote', jsAttr, 'x"); alert(1); ("', 'x&quot;); alert(1); (&quot;'],
  ['jsAttr neutralizes angle brackets', jsAttr, '<img src=x>', '&lt;img src=x&gt;'],
  ['jsAttr handles null', jsAttr, null, ''],
];

let failed = 0;
for (const [desc, fn, input, expected] of cases) {
  const got = fn(input);
  if (got !== expected) {
    console.error(`FAIL ${desc}\n  input:    ${JSON.stringify(input)}\n  expected: ${JSON.stringify(expected)}\n  got:      ${JSON.stringify(got)}`);
    failed++;
  } else {
    console.log(`OK   ${desc}`);
  }
}

// End-to-end: simulate the browser pipeline for an inline handler. The
// attribute value is entity-decoded first, THEN parsed as JS — assert the
// hostile input cannot break out of the call.
const hostile = "x'); alert(1); ('";
const attr = `onclick="editUser('${jsAttr(hostile)}')"`;
const decoded = attr.replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>');
const argStart = decoded.indexOf("editUser('") + "editUser('".length;
const argEnd = decoded.lastIndexOf("')");
const jsString = decoded.slice(argStart - 1, argEnd + 1); // includes surrounding quotes
let roundTrips = false;
try { roundTrips = eval(jsString) === hostile; } catch { roundTrips = false; }
if (!roundTrips) { console.error('FAIL jsAttr end-to-end round-trip through entity decoding + JS parse'); failed++; }
else console.log('OK   jsAttr end-to-end: hostile value survives decode+parse inside the string, no code escape');

console.log(failed ? `\n${failed} escaping test(s) FAILED.` : '\nAll escaping tests passed.');
process.exit(failed ? 1 : 0);
