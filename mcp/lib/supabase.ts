// Talks to the Xcluice Play Supabase project exactly like the Android app does:
// signs in as the developer account, then uses RLS-protected REST + Storage.

const BASE = (process.env.SUPABASE_URL || "https://xcbqhpuvcjdmchbkrjsd.supabase.co").replace(/\/$/, "");
// Publishable (public) key, the same one that ships inside the app.
const ANON = process.env.SUPABASE_PUBLISHABLE_KEY || "sb_publishable_DDJhH8vB4roYrjrOxiigNQ_yfdqPhB4";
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

export async function rest(method: string, path: string, body?: unknown) {
  const res = await fetch(`${BASE}/rest/v1/${path}`, {
    method,
    headers: await headers({ "Content-Type": "application/json", Prefer: "return=representation" }),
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

/** Upload a file under uploads/<developer id>/ and return its public URL. */
export async function uploadFor(kind: "apk" | "icon" | "shot", src: FileSource, hint = "") {
  const s = await getSession();
  const { data, type } = await resolveBytes(src);
  if (kind === "apk" && !(data[0] === 0x50 && data[1] === 0x4b)) throw new Error("That file is not an APK (not a zip archive)");
  const ext = kind === "apk" ? "apk" : /png/.test(type) ? "png" : /webp/.test(type) ? "webp" : "jpg";
  const name = `${kind}_${Date.now()}${hint ? "_" + safe(hint) : ""}.${ext}`;
  const ctype = kind === "apk" ? "application/vnd.android.package-archive" : type;
  return { url: await storagePut(`uploads/${s.userId}/${name}`, data, ctype), size: data.byteLength };
}
