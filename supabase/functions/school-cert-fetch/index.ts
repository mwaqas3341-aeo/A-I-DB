// Supabase Edge Function: school-cert-fetch
//
// READ-ONLY companion to school-cert-upload. Returns the bytes of the certificate / Fard Malikiat
// pictures (and PDFs) stored for a batch of schools so the app can merge them into ONE combined PDF
// in the browser (pdf-lib is already loaded there). Nothing is written, moved or deleted.
//
// Permissions are NOT re-implemented here: the picture list of every school is read as the CALLING user
// (forwarded JWT), so existing RLS on private_schools / public_schools decides which schools they may
// see. Only Drive file ids found in those RLS-scoped rows are ever downloaded — a caller cannot ask
// for an arbitrary Drive id. Drive access itself uses the shared connection (service role), exactly
// like school-cert-upload.
//
// Request : { cert_type, school_keys: string[] (max 10) }
// Response: { success, schools: [{ key, school_name, files: [{ name, type: "image"|"pdf", content_base64 }] }],
//             pending: string[]   // keys not processed yet because the response size cap was reached → call again
//           }

import { createClient } from "jsr:@supabase/supabase-js@2";
import { encodeBase64 } from "jsr:@std/encoding@1/base64";

const GOOGLE_CLIENT_ID = Deno.env.get("GOOGLE_CLIENT_ID")!;
const GOOGLE_CLIENT_SECRET = Deno.env.get("GOOGLE_CLIENT_SECRET")!;
const TOKEN_ENCRYPTION_KEY = Deno.env.get("TOKEN_ENCRYPTION_KEY")!;
const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SUPABASE_ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const SUPABASE_SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...CORS_HEADERS, "Content-Type": "application/json" } });

const MAX_KEYS = 10;
const RESPONSE_BYTE_CAP = 4 * 1024 * 1024; // raw bytes per response (base64 adds ~33%)

type CertKey = "e_license" | "building_fitness" | "health_hygiene" | "fard_malikiat";
type CertPicture = { id: string; name?: string; type?: string };

const CERT_CONFIG: Record<CertKey, { table: string; keyCol: string; picsCol: string }> = {
  e_license:        { table: "private_schools", keyCol: "unique_id", picsCol: "e_license_pics" },
  building_fitness: { table: "private_schools", keyCol: "unique_id", picsCol: "building_fitness_pics" },
  health_hygiene:   { table: "private_schools", keyCol: "unique_id", picsCol: "health_hygiene_pics" },
  fard_malikiat:    { table: "public_schools",  keyCol: "emis",      picsCol: "fard_malikiat_pics" },
};

function normalizePics(v: unknown): CertPicture[] {
  if (Array.isArray(v)) return v as CertPicture[];
  if (typeof v === "string" && v) { try { const a = JSON.parse(v); return Array.isArray(a) ? a : []; } catch { return []; } }
  return [];
}

async function getAesKey() {
  const raw = Uint8Array.from(atob(TOKEN_ENCRYPTION_KEY), c => c.charCodeAt(0));
  return crypto.subtle.importKey("raw", raw, { name: "AES-GCM" }, false, ["decrypt"]);
}
async function decryptToken(encoded: string): Promise<string> {
  const key = await getAesKey();
  const combined = Uint8Array.from(atob(encoded), c => c.charCodeAt(0));
  const buf = await crypto.subtle.decrypt({ name: "AES-GCM", iv: combined.slice(0, 12) }, key, combined.slice(12));
  return new TextDecoder().decode(buf);
}
async function getAccessToken(admin: ReturnType<typeof createClient>): Promise<string> {
  const { data: conn } = await admin.from("fund_google_connection").select("refresh_token_encrypted").eq("id", 1).single();
  if (!conn?.refresh_token_encrypted) throw new Error("Google Drive account is not connected.");
  const refreshToken = await decryptToken(conn.refresh_token_encrypted);
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ client_id: GOOGLE_CLIENT_ID, client_secret: GOOGLE_CLIENT_SECRET, refresh_token: refreshToken, grant_type: "refresh_token" }),
  });
  const data = await res.json();
  if (!res.ok || !data.access_token) throw new Error("Google Drive connection has expired; ask an Admin to reconnect it.");
  return data.access_token as string;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS_HEADERS });
  if (req.method !== "POST") return json({ success: false, message: "Method not allowed." }, 405);

  const authHeader = req.headers.get("Authorization") || "";
  if (!authHeader.replace("Bearer ", "")) return json({ success: false, message: "Not authenticated." }, 401);

  const body = await req.json().catch(() => null);
  if (!body) return json({ success: false, message: "Invalid request body." }, 400);

  const cfg = CERT_CONFIG[body.cert_type as CertKey];
  if (!cfg) return json({ success: false, message: "Unknown certificate type." }, 400);
  const keys: string[] = Array.isArray(body.school_keys)
    ? [...new Set(body.school_keys.map((k: unknown) => String(k || "").trim()).filter(Boolean))] as string[]
    : [];
  if (!keys.length) return json({ success: false, message: "No schools given." }, 400);
  if (keys.length > MAX_KEYS) return json({ success: false, message: `At most ${MAX_KEYS} schools per request.` }, 400);

  const authClient = createClient(SUPABASE_URL, SUPABASE_ANON_KEY, { global: { headers: { Authorization: authHeader } } });
  const admin = createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY);

  try {
    // RLS-scoped read: schools the caller cannot see simply do not come back.
    const { data: rows, error } = await authClient
      .from(cfg.table).select(`${cfg.keyCol}, school_name, ${cfg.picsCol}`).in(cfg.keyCol, keys);
    if (error) return json({ success: false, message: error.message }, 500);
    const byKey = new Map((rows || []).map((r: Record<string, unknown>) => [String(r[cfg.keyCol]), r]));

    const accessToken = await getAccessToken(admin);
    const out: { key: string; school_name: string; files: { name: string; type: string; content_base64: string }[] }[] = [];
    const pending: string[] = [];
    let total = 0;

    for (const key of keys) {
      const row = byKey.get(key);
      if (!row) continue;                                   // not visible to this user / not found
      if (total >= RESPONSE_BYTE_CAP && out.length) { pending.push(key); continue; }
      const pics = normalizePics((row as Record<string, unknown>)[cfg.picsCol]);
      const files: { name: string; type: string; content_base64: string }[] = [];
      for (const p of pics) {
        if (!p?.id) continue;
        const r = await fetch(`https://www.googleapis.com/drive/v3/files/${encodeURIComponent(p.id)}?alt=media`,
          { headers: { Authorization: `Bearer ${accessToken}` } });
        if (!r.ok) { console.error("Drive download failed", p.id, r.status); continue; }
        const bytes = new Uint8Array(await r.arrayBuffer());
        total += bytes.length;
        const isPdf = p.type === "pdf" || /\.pdf$/i.test(p.name || "") ||
          (bytes.length > 4 && bytes[0] === 0x25 && bytes[1] === 0x50 && bytes[2] === 0x44 && bytes[3] === 0x46);
        files.push({ name: p.name || "file", type: isPdf ? "pdf" : "image", content_base64: encodeBase64(bytes) });
      }
      out.push({ key, school_name: String((row as Record<string, unknown>).school_name || ""), files });
    }
    return json({ success: true, schools: out, pending });
  } catch (e) {
    return json({ success: false, message: (e as Error).message || "Could not fetch the files." }, 500);
  }
});
