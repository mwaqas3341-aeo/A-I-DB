// Supabase Edge Function: school-cert-upload
//
// Uploads (already client-compressed) JPG certificate/document pictures
// for a Private or Public school to the SAME shared Google Drive account
// used everywhere else in this app (aeomarkazfatehpur@gmail.com, via the
// existing fund_google_connection row — no new OAuth setup) but under a
// DEDICATED, SEPARATE Drive root (cert_root_folder_id) that is entirely
// independent of the NSB/FTF fund root_folder_id. Certificate photos are
// never nested inside the fund folder tree, so they aren't exposed to
// whoever has access to fund/NSB folders.
//
// PDF ATTACHMENTS: document types flagged `allowPdf` in CERT_CONFIG (currently
// only the public-school Fard Malikiat / property documents) also accept a PDF
// (content_type "application/pdf", up to MAX_PDF_BYTES, validated by its %PDF
// signature). Every other type stays JPG-only exactly as before. Each saved
// entry carries type: "image" | "pdf" so the app can label it.
//
// Folder layout (created on first use, cached in school_cert_drive_folders
// — a service-role-only table; its folder ids are never exposed to any
// user, in any response this function returns):
//   <cert root> / Private school certificates / E liscense
//   <cert root> / Private school certificates / Health and hugiene
//   <cert root> / Private school certificates / Building Fitness
//   <cert root> / Public school documents / Fard Malikiat Pictures
//
// MULTIPLE pictures per (school, certificate type) are supported: each
// upload APPENDS a {id, url, name, size, uploaded_at, type} entry to that
// field's JSON array column (e.g. private_schools.e_license_pics) —
// nothing is ever auto-deleted on upload. A separate `action: "delete"`
// call removes exactly one picture (by its Drive file id) from both
// Drive and the array, for someone who uploaded the wrong file.
//
// Permissions are delegated to the app's EXISTING Postgres RLS policies
// on private_schools/public_schools (not re-implemented here): the read
// that finds the current array and the write that saves the appended/
// filtered array both run as the CALLING user (forwarded JWT), so a
// user who can't see/edit a given school can't touch its certificate
// pictures either — and one school's pictures can never be attached to
// another school's row, since every read/write targets a single primary
// key value the RLS already scoped access to.
// Google Drive access itself needs the shared service account's
// refresh token, which only the admin-only fund_google_connection table
// holds — that part runs on the service-role client, same as
// sne-export-to-drive.

import { createClient } from "jsr:@supabase/supabase-js@2";

const GOOGLE_CLIENT_ID = Deno.env.get("GOOGLE_CLIENT_ID")!;
const GOOGLE_CLIENT_SECRET = Deno.env.get("GOOGLE_CLIENT_SECRET")!;
const TOKEN_ENCRYPTION_KEY = Deno.env.get("TOKEN_ENCRYPTION_KEY")!;
const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SUPABASE_ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const SUPABASE_SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;

const CERT_ROOT_FOLDER_NAME = "School Certificates & Documents";

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};
function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { ...CORS_HEADERS, "Content-Type": "application/json" } });
}

// The client compresses every picture down to ~50 KB before it ever
// reaches this function. This is just a generous safety-net ceiling —
// not the actual target — so a client bug or an unusually stubborn
// image can never turn into a multi-megabyte Drive upload.
const MAX_BYTES = 400 * 1024;
// PDFs are not compressed by the client, so they get their own, larger ceiling.
const MAX_PDF_BYTES = 5 * 1024 * 1024;

type CertKey = "e_license" | "building_fitness" | "health_hygiene" | "fard_malikiat";

type CertPicture = { id: string; url: string; name?: string; size?: number; uploaded_at?: string; type?: string };

const CERT_CONFIG: Record<CertKey, {
  schoolType: "private" | "public";
  table: string;
  keyCol: string;
  picsCol: string;
  folderPath: [string, string];
  allowPdf?: boolean;
}> = {
  e_license: {
    schoolType: "private", table: "private_schools", keyCol: "unique_id",
    picsCol: "e_license_pics",
    folderPath: ["Private school certificates", "E liscense"],
  },
  building_fitness: {
    schoolType: "private", table: "private_schools", keyCol: "unique_id",
    picsCol: "building_fitness_pics",
    folderPath: ["Private school certificates", "Building Fitness"],
  },
  health_hygiene: {
    schoolType: "private", table: "private_schools", keyCol: "unique_id",
    picsCol: "health_hygiene_pics",
    folderPath: ["Private school certificates", "Health and hugiene"],
  },
  fard_malikiat: {
    schoolType: "public", table: "public_schools", keyCol: "emis",
    picsCol: "fard_malikiat_pics",
    folderPath: ["Public school documents", "Fard Malikiat Pictures"],
    allowPdf: true,
  },
};

function parsePics(text: unknown): CertPicture[] {
  if (!text || typeof text !== "string") return [];
  try {
    const arr = JSON.parse(text);
    return Array.isArray(arr) ? arr : [];
  } catch {
    return [];
  }
}

// ── Token decrypt + refresh (identical approach to sne-export-to-drive) ──
async function getAesKey() {
  const raw = Uint8Array.from(atob(TOKEN_ENCRYPTION_KEY), c => c.charCodeAt(0));
  return crypto.subtle.importKey("raw", raw, { name: "AES-GCM" }, false, ["decrypt"]);
}
async function decryptToken(encoded: string): Promise<string> {
  const key = await getAesKey();
  const combined = Uint8Array.from(atob(encoded), c => c.charCodeAt(0));
  const plainBuf = await crypto.subtle.decrypt({ name: "AES-GCM", iv: combined.slice(0, 12) }, key, combined.slice(12));
  return new TextDecoder().decode(plainBuf);
}
async function getAccessToken(adminClient: ReturnType<typeof createClient>) {
  const { data: conn } = await adminClient.from("fund_google_connection")
    .select("refresh_token_encrypted, root_folder_id, cert_root_folder_id").eq("id", 1).single();
  if (!conn?.refresh_token_encrypted) throw new Error("Google Drive account is not connected.");
  const refreshToken = await decryptToken(conn.refresh_token_encrypted);
  const tokenRes = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ client_id: GOOGLE_CLIENT_ID, client_secret: GOOGLE_CLIENT_SECRET, refresh_token: refreshToken, grant_type: "refresh_token" }),
  });
  const tokenData = await tokenRes.json();
  if (!tokenRes.ok || !tokenData.access_token) throw new Error("Google Drive connection has expired; ask an Admin to reconnect it.");
  return {
    accessToken: tokenData.access_token as string,
    fundRootFolderId: conn.root_folder_id as string,
    certRootFolderId: (conn.cert_root_folder_id as string | null) || null,
  };
}

async function driveFindOrCreateFolder(accessToken: string, name: string, parentId: string): Promise<string> {
  const q = encodeURIComponent(`name='${name.replace(/'/g, "\\'")}' and mimeType='application/vnd.google-apps.folder' and trashed=false and '${parentId}' in parents`);
  const searchRes = await fetch(`https://www.googleapis.com/drive/v3/files?q=${q}&fields=files(id)`, { headers: { Authorization: `Bearer ${accessToken}` } });
  const searchData = await searchRes.json();
  if (searchRes.ok && searchData.files?.length) return searchData.files[0].id;
  const createRes = await fetch("https://www.googleapis.com/drive/v3/files?fields=id", {
    method: "POST", headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": "application/json" },
    body: JSON.stringify({ name, mimeType: "application/vnd.google-apps.folder", parents: [parentId] }),
  });
  const createData = await createRes.json();
  if (!createRes.ok) throw new Error(createData.error?.message || `Could not create folder "${name}"`);
  return createData.id;
}

async function driveMoveFolder(accessToken: string, folderId: string, newParentId: string, oldParentId: string): Promise<void> {
  const res = await fetch(
    `https://www.googleapis.com/drive/v3/files/${folderId}?addParents=${newParentId}&removeParents=${oldParentId}&fields=id,parents`,
    { method: "PATCH", headers: { Authorization: `Bearer ${accessToken}` } }
  );
  if (!res.ok) {
    const data = await res.json().catch(() => ({}));
    throw new Error(data.error?.message || `Could not move folder (HTTP ${res.status}).`);
  }
}

async function getOrCreateCertRoot(
  adminClient: ReturnType<typeof createClient>,
  accessToken: string,
  certRootFolderId: string | null,
  fundRootFolderId: string,
): Promise<string> {
  if (certRootFolderId) return certRootFolderId;

  const newRootId = await driveFindOrCreateFolder(accessToken, CERT_ROOT_FOLDER_NAME, "root");

  const { data: cachedTop } = await adminClient
    .from("school_cert_drive_folders")
    .select("folder_id")
    .eq("cache_key", "Private school certificates")
    .maybeSingle();
  if (cachedTop?.folder_id) {
    try {
      await driveMoveFolder(accessToken, cachedTop.folder_id as string, newRootId, fundRootFolderId);
      console.log("Self-heal: moved 'Private school certificates' out of the NSB fund root.");
    } catch (e) {
      console.error("Self-heal move skipped/failed (continuing):", (e as Error).message);
    }
  }

  await adminClient.from("fund_google_connection").update({ cert_root_folder_id: newRootId }).eq("id", 1);
  return newRootId;
}

async function resolveFolderId(adminClient: ReturnType<typeof createClient>, accessToken: string, rootFolderId: string, path: [string, string]): Promise<string> {
  const cacheKey = path.join("/");
  const { data: cached } = await adminClient.from("school_cert_drive_folders").select("folder_id").eq("cache_key", cacheKey).maybeSingle();
  if (cached?.folder_id) return cached.folder_id as string;

  let parentId = rootFolderId;
  let builtKey = "";
  for (const segment of path) {
    builtKey = builtKey ? `${builtKey}/${segment}` : segment;
    const { data: segCached } = await adminClient.from("school_cert_drive_folders").select("folder_id").eq("cache_key", builtKey).maybeSingle();
    if (segCached?.folder_id) {
      parentId = segCached.folder_id as string;
      continue;
    }
    const folderId = await driveFindOrCreateFolder(accessToken, segment, parentId);
    await adminClient.from("school_cert_drive_folders").upsert({ cache_key: builtKey, folder_id: folderId, updated_at: new Date().toISOString() }, { onConflict: "cache_key" });
    parentId = folderId;
  }
  return parentId;
}

async function driveDeleteFile(accessToken: string, fileId: string): Promise<void> {
  const res = await fetch(`https://www.googleapis.com/drive/v3/files/${fileId}`, {
    method: "DELETE", headers: { Authorization: `Bearer ${accessToken}` },
  });
  if (!res.ok && res.status !== 404) {
    const data = await res.json().catch(() => ({}));
    throw new Error(data.error?.message || `Could not remove the file (HTTP ${res.status}).`);
  }
}

async function driveCreateFile(accessToken: string, folderId: string, name: string, bytes: Uint8Array, mimeType = "image/jpeg"): Promise<{ id: string; webViewLink: string }> {
  const boundary = "cert_upload_" + crypto.randomUUID();
  const metadata = { name, parents: [folderId] };
  const encoder = new TextEncoder();
  const parts: Uint8Array[] = [
    encoder.encode(`--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(metadata)}\r\n`),
    encoder.encode(`--${boundary}\r\nContent-Type: ${mimeType}\r\n\r\n`),
    bytes,
    encoder.encode(`\r\n--${boundary}--`),
  ];
  const total = parts.reduce((s, p) => s + p.length, 0);
  const body = new Uint8Array(total); let off = 0;
  for (const p of parts) { body.set(p, off); off += p.length; }
  const res = await fetch("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,webViewLink", {
    method: "POST", headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": `multipart/related; boundary=${boundary}` }, body,
  });
  const data = await res.json();
  if (!res.ok) throw new Error(data.error?.message || "Drive upload failed.");
  return { id: data.id, webViewLink: data.webViewLink || `https://drive.google.com/file/d/${data.id}/view` };
}

function sanitizeName(name: string): string {
  return (name || "certificate").replace(/[\\/:*?"<>|]/g, "-").trim().slice(0, 120) || "certificate";
}

function base64ToBytes(b64: string): Uint8Array {
  const bin = atob(b64);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  return bytes;
}

// "%PDF" file signature
function looksLikePdf(b: Uint8Array): boolean {
  return b.length > 4 && b[0] === 0x25 && b[1] === 0x50 && b[2] === 0x44 && b[3] === 0x46;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS_HEADERS });
  if (req.method !== "POST") return jsonResponse({ success: false, message: "Method not allowed." }, 405);

  const authHeader = req.headers.get("Authorization") || "";
  const jwt = authHeader.replace("Bearer ", "");
  if (!jwt) return jsonResponse({ success: false, message: "Not authenticated." }, 401);

  const body = await req.json().catch(() => null);
  if (!body) return jsonResponse({ success: false, message: "Invalid request body." }, 400);

  const action = (body.action === "delete") ? "delete" : "add";
  const certType = body.cert_type as CertKey;
  const schoolType = body.school_type as string;
  const schoolKey = String(body.school_key || "").trim();

  const cfg = CERT_CONFIG[certType];
  if (!cfg) return jsonResponse({ success: false, message: "Unknown certificate type." }, 400);
  if (cfg.schoolType !== schoolType) return jsonResponse({ success: false, message: "Certificate type does not match school type." }, 400);
  if (!schoolKey) return jsonResponse({ success: false, message: "Missing school reference." }, 400);

  const isPdf = action === "add" && String(body.content_type || "").toLowerCase() === "application/pdf";
  if (isPdf && !cfg.allowPdf) {
    return jsonResponse({ success: false, message: "PDF files are not accepted for this document type. Please upload a JPG picture." }, 400);
  }

  const authClient = createClient(SUPABASE_URL, SUPABASE_ANON_KEY, { global: { headers: { Authorization: authHeader } } });
  const adminClient = createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY);

  try {
    const { data: schoolRow, error: rowErr } = await authClient
      .from(cfg.table)
      .select(`${cfg.keyCol}, school_name, ${cfg.picsCol}`)
      .eq(cfg.keyCol, schoolKey)
      .maybeSingle();
    if (rowErr) return jsonResponse({ success: false, message: rowErr.message }, 500);
    if (!schoolRow) return jsonResponse({ success: false, message: "School not found, or you do not have permission to edit it." }, 403);

    const currentPics = parsePics((schoolRow as Record<string, unknown>)[cfg.picsCol]);

    if (action === "delete") {
      const driveId = String(body.drive_id || "").trim();
      if (!driveId) return jsonResponse({ success: false, message: "Missing picture reference." }, 400);
      if (!currentPics.some(p => p.id === driveId)) {
        return jsonResponse({ success: false, message: "That picture no longer exists for this school." }, 404);
      }

      const { accessToken } = await getAccessToken(adminClient);
      try { await driveDeleteFile(accessToken, driveId); }
      catch (e) { console.error("Drive delete failed (still removing from the list):", (e as Error).message); }

      const nextPics = currentPics.filter(p => p.id !== driveId);
      const { error: updateErr, data: updated } = await authClient
        .from(cfg.table)
        .update({ [cfg.picsCol]: JSON.stringify(nextPics), updated_at: new Date().toISOString() })
        .eq(cfg.keyCol, schoolKey)
        .select(cfg.keyCol);
      if (updateErr || !updated || !updated.length) {
        return jsonResponse({ success: false, message: updateErr?.message || "Could not update the picture list." }, 403);
      }
      return jsonResponse({ success: true, pictures: nextPics });
    }

    const filename = String(body.filename || (isPdf ? "document.pdf" : "certificate.jpg"));
    const contentBase64 = String(body.content_base64 || "");
    if (!contentBase64) return jsonResponse({ success: false, message: isPdf ? "No PDF data received." : "No image data received." }, 400);

    let bytes: Uint8Array;
    try { bytes = base64ToBytes(contentBase64); }
    catch { return jsonResponse({ success: false, message: isPdf ? "Could not decode the uploaded PDF." : "Could not decode the uploaded image." }, 400); }
    if (bytes.length === 0) return jsonResponse({ success: false, message: isPdf ? "Uploaded PDF is empty." : "Uploaded image is empty." }, 400);

    if (isPdf) {
      if (!looksLikePdf(bytes)) return jsonResponse({ success: false, message: "That file is not a valid PDF." }, 400);
      if (bytes.length > MAX_PDF_BYTES) return jsonResponse({ success: false, message: "PDF is too large. Maximum size is 5 MB." }, 400);
    } else if (bytes.length > MAX_BYTES) {
      return jsonResponse({ success: false, message: "Image is too large even after compression. Please try a smaller/simpler photo." }, 400);
    }

    const { accessToken, fundRootFolderId, certRootFolderId } = await getAccessToken(adminClient);
    const certRoot = await getOrCreateCertRoot(adminClient, accessToken, certRootFolderId, fundRootFolderId);
    const folderId = await resolveFolderId(adminClient, accessToken, certRoot, cfg.folderPath);

    const schoolName = (schoolRow as Record<string, unknown>).school_name as string | undefined;
    let fileName = sanitizeName(`${schoolKey}${schoolName ? " - " + schoolName : ""} - ${filename}`);
    if (isPdf && !/\.pdf$/i.test(fileName)) fileName = fileName.slice(0, 116) + ".pdf";
    const created = await driveCreateFile(accessToken, folderId, fileName, bytes, isPdf ? "application/pdf" : "image/jpeg");

    const nextPics: CertPicture[] = [...currentPics, {
      id: created.id,
      url: created.webViewLink,
      name: fileName,
      size: bytes.length,
      uploaded_at: new Date().toISOString(),
      type: isPdf ? "pdf" : "image",
    }];

    const { error: updateErr, data: updated } = await authClient
      .from(cfg.table)
      .update({ [cfg.picsCol]: JSON.stringify(nextPics), updated_at: new Date().toISOString() })
      .eq(cfg.keyCol, schoolKey)
      .select(cfg.keyCol);

    if (updateErr || !updated || !updated.length) {
      try { await driveDeleteFile(accessToken, created.id); } catch { /* best effort */ }
      return jsonResponse({ success: false, message: updateErr?.message || "Could not save the picture reference." }, 403);
    }

    return jsonResponse({ success: true, drive_id: created.id, url: created.webViewLink, pictures: nextPics });
  } catch (e) {
    const message = e instanceof Error ? e.message : "Unknown error.";
    return jsonResponse({ success: false, message }, 500);
  }
});
