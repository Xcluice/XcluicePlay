import { createHash } from "node:crypto";
// Talks to the Xcluice Play Supabase project exactly like the Android app does:
// signs in as the developer account, then uses RLS-protected REST + Storage.

const BASE = (process.env.SUPABASE_URL || "https://xcbqhpuvcjdmchbkrjsd.supabase.co").replace(/\/$/, "");
// Publishable (public) key, the same one that ships inside the app.
const ANON = process.env.SUPABASE_PUBLISHABLE_KEY || "sb_publishable_DDJhH8vB4roYrjrOxiigNQ_yfdqPhB4";
export const publicApiKey = ANON;
export const BUCKET = process.env.PLAY_BUCKET || "play-assets";
export const MAX_FILE_BYTES = 50 * 1024 * 1024; // bucket limit
export const publicBase = `${BASE}/storage/v1/object/public/${BUCKET}`;

export class SbError extends Error {
  constructor(public status: number, message: string) { super(message); }
}

type Session = { token: string; refresh: string; exp: number; userId: string };
let session: Session | null = null;

async function authCall(grant: "password" | "refresh_token", body: object): Promise<Session> {
  const res = await fetch(`${BASE}/auth/v1/token?grant_type=${grant}`, {
    method: "POST",
    headers: { apikey: ANON, "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  const j: any = await res.json().catch(() => ({}));
  if (!res.ok || !j.access_token) throw new SbError(res.status, `Developer sign-in failed: ${j.error_description || j.msg || j.message || res.status}`);
  return { token: j.access_token, refresh: j.refresh_token, exp: Date.now() + (j.expires_in ?? 3600) * 1000, userId: j.user.id };
}

export async function getSession(): Promise<Session> {
  if (session && session.exp - Date.now() > 60_000) return session;
  if (session?.refresh) {
    try { return (session = await authCall("refresh_token", { refresh_token: session.refresh })); } catch { /* fall through to password */ }
  }
  const email = process.env.DEV_EMAIL, password = process.env.DEV_PASSWORD;
  if (!email || !password) throw new Error("DEV_EMAIL / DEV_PASSWORD are not configured on the server");
  return (session = await authCall("password", { email, password }));
}

async function headers(extra: Record<string, string> = {}) {
  const s = await getSession();
  return { apikey: ANON, Authorization: `Bearer ${s.token}`, "User-Agent": "xcluiceplay-mcp", ...extra };
}

async function parse(res: Response, what: string) {
  const text = await res.text();
  if (!res.ok) {
    let msg = text;
    try { const j = JSON.parse(text); msg = j.message || j.error || text; } catch {}
    throw new SbError(res.status, `${what} failed (${res.status}): ${String(msg).slice(0, 300)}`);
  }
  return text ? JSON.parse(text) : undefined;
}

export async function rest(method: string, path: string, body?: unknown, prefer = "return=representation") {
  const res = await fetch(`${BASE}/rest/v1/${path}`, {
    method,
    headers: await headers({ "Content-Type": "application/json", Prefer: prefer }),
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return parse(res, `${method} ${path.split("?")[0]}`);
}

export async function storagePut(path: string, data: Uint8Array, contentType: string) {
  const res = await fetch(`${BASE}/storage/v1/object/${BUCKET}/${path}`, {
    method: "POST",
    headers: await headers({ "Content-Type": contentType, "x-upsert": "true", "Content-Length": String(data.byteLength) }),
    body: data as any,
  });
  await parse(res, "Upload");
  return `${publicBase}/${path}`;
}

export async function storageDelete(paths: string[]) {
  if (!paths.length) return;
  const res = await fetch(`${BASE}/storage/v1/object/${BUCKET}`, {
    method: "DELETE",
    headers: await headers({ "Content-Type": "application/json" }),
    body: JSON.stringify({ prefixes: paths }),
  });
  await parse(res, "Delete files");
}

export async function storageList(prefix: string) {
  const res = await fetch(`${BASE}/storage/v1/object/list/${BUCKET}`, {
    method: "POST",
    headers: await headers({ "Content-Type": "application/json" }),
    body: JSON.stringify({ prefix, limit: 200, sortBy: { column: "created_at", order: "desc" } }),
  });
  return (await parse(res, "List files")) as any[];
}

/** Storage path of a file in our bucket, or null if the URL points elsewhere. */
export function pathFromUrl(url?: string | null): string | null {
  if (!url || !url.startsWith(publicBase + "/")) return null;
  return decodeURIComponent(url.slice(publicBase.length + 1).split("?")[0]);
}

export type FileSource = { name?: string; url?: string; base64?: string; content_type?: string };

export async function resolveBytes(src: FileSource): Promise<{ data: Uint8Array; type: string }> {
  let data: Uint8Array, type = src.content_type;
  if (src.base64) data = Buffer.from(src.base64, "base64");
  else if (src.url) {
    const u = new URL(src.url);
    if (u.protocol !== "https:" && !process.env.ALLOW_INSECURE_ASSET_URL) throw new Error("File url must be https");
    const res = await fetch(u, { redirect: "follow" });
    if (!res.ok) throw new Error(`Could not download file (${res.status}) from ${u.host}`);
    const len = Number(res.headers.get("content-length") || 0);
    if (len > MAX_FILE_BYTES) throw new Error(`File is ${len} bytes; the bucket limit is ${MAX_FILE_BYTES} (50 MB)`);
    data = new Uint8Array(await res.arrayBuffer());
    type ||= res.headers.get("content-type") || undefined;
  } else throw new Error("Provide url or base64");
  if (!data.byteLength) throw new Error("File is empty");
  if (data.byteLength > MAX_FILE_BYTES) throw new Error(`File is ${data.byteLength} bytes; the bucket limit is 50 MB`);
  return { data, type: type || "application/octet-stream" };
}

const safe = (s: string) => s.replace(/[^A-Za-z0-9._-]+/g, "_").slice(0, 60);

const kindExt = (kind: string, type = "") => (kind === "apk" ? "apk" : kind === "patch" ? "xpatch" : kind === "manifest" ? "json" : /png/.test(type) ? "png" : /webp/.test(type) ? "webp" : "jpg");

/** One-time link so the agent can PUT a big file straight into storage (bypasses the 4.5 MB serverless body limit). */
export async function createSignedUpload(kind: "apk" | "icon" | "shot" | "patch", ext?: string, hint = "") {
  const s = await getSession();
  const name = `${kind}_${Date.now()}${hint ? "_" + safe(hint) : ""}.${ext || kindExt(kind)}`;
  const path = `uploads/${s.userId}/${name}`;
  const res = await fetch(`${BASE}/storage/v1/object/upload/sign/${BUCKET}/${path}`, {
    method: "POST", headers: await headers({ "Content-Type": "application/json" }), body: "{}",
  });
  const j: any = await parse(res, "Create upload link");
  const rel = String(j.url);
  return {
    upload_url: rel.startsWith("http") ? rel : `${BASE}/storage/v1${rel}`,
    public_url: `${publicBase}/${path}`,
    content_type: kind === "apk" ? "application/vnd.android.package-archive" : kind === "patch" ? "application/octet-stream" : kind === "icon" ? "image/png" : "image/jpeg",
  };
}

/** A file already placed in this developer's folder (via createSignedUpload): validate instead of re-uploading. */
async function adoptUploaded(kind: string, url: string): Promise<{ url: string; size: number; sha256?: string } | null> {
  const s = await getSession();
  const path = pathFromUrl(url);
  if (!path || !path.startsWith(`uploads/${s.userId}/`)) return null;
  const head = await fetch(url, { headers: { Range: "bytes=0-3" } });
  if (head.status === 404 || head.status === 400) throw new Error("That uploaded file was not found. Upload to the upload_url first (HTTP PUT), then call this again.");
  if (!head.ok && head.status !== 206) throw new Error(`Could not check uploaded file (${head.status})`);
  const magic = new Uint8Array(await head.arrayBuffer());
  const total = Number((head.headers.get("content-range") || "").split("/")[1] || head.headers.get("content-length") || 0);
  if (!total) throw new Error("Uploaded file is empty");
  if (kind === "apk" && !(magic[0] === 0x50 && magic[1] === 0x4b)) throw new Error("That file is not an APK (not a zip archive)");
  if (kind === "patch" && !(magic[0] === 0x1f && magic[1] === 0x8b)) throw new Error("That file is not an .xpatch (expected a gzip stream from generate_delta_patch.py)");
  return { url, size: total };
}

/** Upload a file under uploads/<developer id>/ and return its public URL. */
export async function uploadFor(kind: "apk" | "icon" | "shot" | "patch", src: FileSource, hint = ""): Promise<{ url: string; size: number; sha256?: string }> {
  if (src.url) { const adopted = await adoptUploaded(kind, src.url); if (adopted) return adopted; }
  const s = await getSession();
  const { data, type } = await resolveBytes(src);
  if (kind === "apk" && !(data[0] === 0x50 && data[1] === 0x4b)) throw new Error("That file is not an APK (not a zip archive)");
  const ext = kindExt(kind, type);
  const name = `${kind}_${Date.now()}${hint ? "_" + safe(hint) : ""}.${ext}`;
  if (kind === "patch" && !(data[0] === 0x1f && data[1] === 0x8b)) throw new Error("That file is not an .xpatch (expected a gzip stream from generate_delta_patch.py)");
  const ctype = kind === "apk" ? "application/vnd.android.package-archive" : type;
  const sha256 = createHash("sha256").update(data).digest("hex");
  return { url: await storagePut(`uploads/${s.userId}/${name}`, data, ctype), size: data.byteLength, sha256 };
}

/** Store a small JSON file next to the other uploads (used for delta-manifest.json). */
export async function putJson(kind: string, obj: unknown) {
  const s = await getSession();
  const data = new TextEncoder().encode(JSON.stringify(obj, null, 2));
  const path = `uploads/${s.userId}/${kind}_${Date.now()}.json`;
  return { url: await storagePut(path, data, "application/json"), path };
}

/** SHA-256 of a file already in storage (used to verify a patch against an APK that was uploaded via a signed link). */
export async function sha256OfUrl(url: string): Promise<string> {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`Could not read stored file to verify it (${res.status})`);
  const len = Number(res.headers.get("content-length") || 0);
  if (len > MAX_FILE_BYTES) throw new Error("Stored file is larger than the 50 MB limit");
  return createHash("sha256").update(new Uint8Array(await res.arrayBuffer())).digest("hex");
}
