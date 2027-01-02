// Supabase Edge Function: pepris-fetch
//
// Fetches the public "Private Schools with valid eLicenses" list from PEPRIS and
// returns it in the shape js/pepris-sync.js stores into pepris_school_rows.
//
// WHY THIS RUNS SERVER-SIDE
// The portal page is a static site on GitHub Pages, so a browser-side request to
// pepris.pesrp.edu.pk is blocked by CORS. It has to be relayed from a server.
//
// WHY IT PROBES
// /parent_corner renders its table from a background request whose address is not
// visible in the page source, and the A-I-DB admin works from a phone, where
// DevTools is not available. So instead of asking a human to read a network trace,
// this function tries the plausible request shapes in order, keeps a short report
// of what each one returned, and uses the first shape that yields rows. The report
// travels back to the app and can be shown on screen.
//
// SECURITY
//  - the target host is hardcoded: this is NOT a general-purpose URL fetcher, so it
//    cannot be turned into an open proxy by any caller;
//  - it reads only data PEPRIS already publishes to the public, needs no PEPRIS
//    login, and holds no credentials of its own;
//  - it never writes to the database — the app does that, under the admin's own JWT
//    and the admin-only RLS on the pepris_* tables;
//  - deployed with verify_jwt on, so only a signed-in portal user can call it.
//
// Request : { district: string, tehsil: string, probe?: boolean }
// Response: { success, rows: [ { pepris_school_name, pepris_registration_no,
//             pepris_school_level, pepris_school_gender, pepris_license_valid_till,
//             pepris_district, pepris_tehsil, pepris_address, raw } ],
//             shape: string, probe: [ { shape, method, url, status, ctype, bytes,
//                                        rows_seen, sample, error } ] }

const PEPRIS_HOST = "pepris.pesrp.edu.pk";
const BASE = `https://${PEPRIS_HOST}`;
const FETCH_TIMEOUT_MS = 25_000;
const MAX_ROWS = 5000;          // one district + tehsil; refuse to pull the province
const SAMPLE_CHARS = 240;

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...CORS_HEADERS, "Content-Type": "application/json" } });

// ── the eight columns the public list publishes, in its own order ───────────
const FIELD_ORDER = [
  "pepris_school_name", "pepris_school_level", "pepris_school_gender",
  "pepris_registration_no", "pepris_license_valid_till",
  "pepris_district", "pepris_tehsil", "pepris_address",
];
// Header words → our field names. Loosely matched, so a renamed column or a
// different order in PEPRIS's own markup does not silently shuffle values into
// the wrong field.
const HEADER_WORDS: [string[], string][] = [
  [["schoolname", "name"], "pepris_school_name"],
  [["schoollevel", "level"], "pepris_school_level"],
  [["schoolgender", "gender"], "pepris_school_gender"],
  [["registrationnumber", "registration", "regno", "regist"], "pepris_registration_no"],
  [["elicensevalidtill", "validtill", "valid", "expiry"], "pepris_license_valid_till"],
  [["district"], "pepris_district"],
  [["tehsil"], "pepris_tehsil"],
  [["address"], "pepris_address"],
];
const norm = (s: unknown) => String(s ?? "").replace(/[\u200B\u200C\u200D\uFEFF\u00AD]/g, "").replace(/\s+/g, " ").trim();
const key = (s: unknown) => norm(s).toLowerCase().replace(/[^a-z0-9]/g, "");
function isoDate(v: string): string | null {
  const s = norm(v);
  if (/^\d{4}-\d{2}-\d{2}$/.test(s)) return s;
  const m = s.match(/^(\d{1,2})[/.-](\d{1,2})[/.-](\d{4})$/);
  if (m) return `${m[3]}-${m[2].padStart(2, "0")}-${m[1].padStart(2, "0")}`;
  return null;
}

function mapCells(headers: string[], cells: string[]): Record<string, string | null> | null {
  const idx: Record<string, number> = {};
  headers.forEach((h, i) => {
    const hk = key(h);
    for (const [words, field] of HEADER_WORDS) {
      if (idx[field] !== undefined) continue;
      if (words.some((w) => hk === w || hk.includes(w))) { idx[field] = i; break; }
    }
  });
  if (idx.pepris_school_name === undefined) return null;
  const out: Record<string, string | null> = {};
  for (const f of FIELD_ORDER) {
    const raw = idx[f] !== undefined ? norm(cells[idx[f]]) : "";
    out[f] = f === "pepris_license_valid_till" ? (raw ? isoDate(raw) : null) : raw;
  }
  return out.pepris_school_name ? out : null;
}

// Rows from a JSON response: Yajra/Laravel DataTables returns { data: [[..]] }
// or { data: [{..}] }; some endpoints wrap it in { records: [...] }.
function rowsFromJson(text: string, district: string, tehsil: string): Record<string, string | null>[] {
  let j: unknown;
  try { j = JSON.parse(text); } catch { return []; }
  const o = j as Record<string, unknown>;
  const arr = (Array.isArray(o?.data) ? o.data : Array.isArray(o?.records) ? o.records
    : Array.isArray(o?.rows) ? o.rows : Array.isArray(j) ? (j as unknown[]) : []) as unknown[];
  if (!arr.length) return [];
  const out: Record<string, string | null>[] = [];
  for (const item of arr) {
    if (Array.isArray(item)) {
      // DataTables sends each row as an array of the table's cells
      const r = mapCells(FIELD_ORDER, item.map(String));
      if (r) out.push(r);
    } else if (item && typeof item === "object") {
      // an object row: match its keys against the header words
      const rec = item as Record<string, unknown>;
      const keys = Object.keys(rec);
      const vals = keys.map((k) => rec[k]);
      const r = mapCells(keys, vals.map((v) => String(v ?? "")));
      if (r) out.push(r);
    }
  }
  // keep only the requested area when the endpoint ignores the filter
  return out.filter((r) =>
    (!r.pepris_district || key(r.pepris_district) === key(district)) &&
    (!r.pepris_tehsil || key(r.pepris_tehsil) === key(tehsil)));
}

// Rows from HTML: strip tag attributes first, because DataTables marks up each
// cell and a naive <td>(.*?)</td> capture drags the tags into the values.
function rowsFromHtml(html: string, district: string, tehsil: string): Record<string, string | null>[] {
  const trRe = /<tr[^>]*>([\s\S]*?)<\/tr>/gi;
  const head: string[] = [];
  const out: Record<string, string | null>[] = [];
  let m: RegExpExecArray | null;
  while ((m = trRe.exec(html)) !== null) {
    const cells = [...m[1].matchAll(/<t[dh][^>]*>([\s\S]*?)<\/t[dh]>/gi)]
      .map((c) => norm(c[1].replace(/<[^>]*>/g, " ").replace(/&nbsp;/gi, " ")
        .replace(/&amp;/gi, "&").replace(/&lt;/gi, "<").replace(/&gt;/gi, ">").replace(/&quot;/gi, '"')));
    if (!cells.length) continue;
    if (!head.length) {
      if (cells.some((c) => key(c) === "schoolname" || key(c).includes("school"))) { head.push(...cells); }
      continue;
    }
    const r = mapCells(head, cells);
    if (r) out.push(r);
  }
  return out.filter((r) =>
    (!r.pepris_district || key(r.pepris_district) === key(district)) &&
    (!r.pepris_tehsil || key(r.pepris_tehsil) === key(tehsil)));
}

// Request shapes worth trying, cheapest and most likely first. `body` is sent as
// a form body, which is exactly what a jQuery DataTables server-side request does.
function candidates(district: string, tehsil: string) {
  const cols = FIELD_ORDER.map((_, i) =>
    `columns[${i}][data]=${i}&columns[${i}][name]=&columns[${i}][searchable]=true&columns[${i}][orderable]=true&columns[${i}][search][value]=`).join("&");
  const dtBody = `draw=1&start=0&length=${MAX_ROWS}&${cols}&search[value]=&search[regex]=false`;
  return [
    { shape: "POST /parent_corner (DataTables form)", method: "POST", url: "/parent_corner",
      body: `${dtBody}&district=${encodeURIComponent(district)}&tehsil=${encodeURIComponent(tehsil)}`,
      type: "form", parse: "auto" },
    { shape: "POST /parent_corner (body cols only)", method: "POST", url: "/parent_corner",
      body: dtBody, type: "form", parse: "auto" },
    { shape: "POST /parent_corner/data", method: "POST", url: "/parent_corner/data",
      body: dtBody, type: "form", parse: "auto" },
    { shape: "GET /parent_corner?district&tehsil", method: "GET",
      url: `/parent_corner?district=${encodeURIComponent(district)}&tehsil=${encodeURIComponent(tehsil)}`,
      type: "none", parse: "html" },
    { shape: "GET /api/parent-corner", method: "GET",
      url: `/api/parent-corner?district=${encodeURIComponent(district)}&tehsil=${encodeURIComponent(tehsil)}`,
      type: "none", parse: "json" },
    { shape: "GET /parent_corner (page, server-rendered rows)", method: "GET", url: "/parent_corner",
      type: "none", parse: "html" },
  ];
}

async function timedFetch(url: string, init: RequestInit): Promise<Response> {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), FETCH_TIMEOUT_MS);
  try { return await fetch(url, { ...init, signal: ctl.signal, redirect: "follow" }); }
  finally { clearTimeout(t); }
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS_HEADERS });

  let district = "", tehsil = "", probeOnly = false;
  if (req.method === "POST") {
    const b = await req.json().catch(() => null);
    district = norm(b?.district); tehsil = norm(b?.tehsil); probeOnly = !!b?.probe;
  } else if (req.method === "GET") {
    // diagnostic convenience: ?probe=1&district=..&tehsil=..
    const u = new URL(req.url);
    district = norm(u.searchParams.get("district")); tehsil = norm(u.searchParams.get("tehsil"));
    probeOnly = u.searchParams.get("probe") === "1";
  } else {
    return json({ success: false, message: "Method not allowed." }, 405);
  }
  if (!district || !tehsil) return json({ success: false, message: "District and Tehsil are both required." }, 400);

  const probe: Record<string, unknown>[] = [];
  for (const c of candidates(district, tehsil)) {
    const entry: Record<string, unknown> = { shape: c.shape, method: c.method, url: BASE + c.url };
    try {
      const res = await timedFetch(BASE + c.url, c.method === "POST"
        ? { method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
              "X-Requested-With": "XMLHttpRequest", "Accept": "application/json, text/javascript, */*; q=0.01" },
            body: c.body ?? "" }
        : { method: "GET", headers: { "X-Requested-With": "XMLHttpRequest", "Accept": "text/html,application/json" } });
      const text = await res.text();
      entry.status = res.status;
      entry.ctype = res.headers.get("content-type") || "";
      entry.bytes = text.length;
      let rows: Record<string, string | null>[] = [];
      if (c.parse === "json") rows = rowsFromJson(text, district, tehsil);
      else if (c.parse === "html") rows = rowsFromHtml(text, district, tehsil);
      else rows = rowsFromJson(text, district, tehsil).length ? rowsFromJson(text, district, tehsil) : rowsFromHtml(text, district, tehsil);
      entry.rows_seen = rows.length;
      entry.sample = text.slice(0, SAMPLE_CHARS).replace(/\s+/g, " ");
      if (rows.length) {
        probe.push(entry);
        if (probeOnly) return json({ success: true, probe, rows: rows.slice(0, 5), shape: c.shape, total: rows.length });
        return json({
          success: true, shape: c.shape, rows: rows.slice(0, MAX_ROWS),
          rows_returned: Math.min(rows.length, MAX_ROWS), probe,
        });
      }
    } catch (e) {
      entry.error = (e as Error).message || String(e);
    }
    probe.push(entry);
  }
  return json({
    success: false, rows: [], probe,
    message: "Reached PEPRIS but could not find the school list. Every request shape tried is listed in `probe` — "
      + "if a shape shows status 200 with rows_seen 0, the endpoint needs a different parameter name; "
      + "if all show an error or 404, the public list may now be loaded from an address this function does not know.",
  }, 502);
});
