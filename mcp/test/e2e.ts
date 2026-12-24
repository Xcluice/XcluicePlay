import http from "node:http";
import { createHash, randomBytes } from "node:crypto";
import { gzipSync } from "node:zlib";
import assert from "node:assert/strict";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";

// ---- fake Supabase (auth + PostgREST + Storage, with the same owner rule as RLS) ----
const UID = "uid-mominx";
const apps: any[] = [];
const overrides: any[] = [];
import { readFileSync } from "node:fs";
const devs = [{ id: UID, username: "mominx", company_name: "MominX", logo_url: "" }];
const files = new Map<string, number>();
const blobs = new Map<string, Buffer>();
let logins = 0;
const json = (res: http.ServerResponse, code: number, b?: unknown) => { res.writeHead(code, { "Content-Type": "application/json" }); res.end(b === undefined ? "" : JSON.stringify(b)); };
const match = (row: any, q: URLSearchParams) => [...q].every(([k, v]) => !v.startsWith("eq.") || String(row[k]) === decodeURIComponent(v.slice(3)));
const fake = http.createServer(async (req, res) => {
  const url = new URL(req.url!, "http://x"); const p = url.pathname;
  const chunks: Buffer[] = []; for await (const c of req) chunks.push(c as Buffer); const raw = Buffer.concat(chunks);
  if (p === "/fixture/StoreCatalog.kt") { res.writeHead(200); return res.end(readFileSync(new URL("./StoreCatalog.fixture.kt", import.meta.url))); }
  if (p === "/dl/app.apk") { res.writeHead(200); return res.end(Buffer.concat([Buffer.from("PK"), Buffer.alloc(3000, 1)])); }
  if (p === "/auth/v1/token") {
    const b = JSON.parse(raw.toString()); logins++;
    if (url.searchParams.get("grant_type") === "password" && b.password !== "pw") return json(res, 400, { error_description: "Invalid login credentials" });
    return json(res, 200, { access_token: "jwt", refresh_token: "r", expires_in: 3600, user: { id: UID } });
  }
  if (req.method === "GET" && p.startsWith("/storage/v1/object/public/")) { const b = blobs.get(decodeURIComponent(p.replace("/storage/v1/object/public/play-assets/", ""))); if (!b) return json(res, 404, { message: "not found" }); if (!req.headers.range) { res.writeHead(200, { "Content-Length": b.length }); return res.end(b); } res.writeHead(206, { "Content-Range": `bytes 0-3/${b.length}` }); return res.end(b.subarray(0, 4)); }
  if (req.method === "PUT" && p.startsWith("/storage/v1/object/upload/sign/")) { const k = decodeURIComponent(p.replace("/storage/v1/object/upload/sign/play-assets/", "")); if (url.searchParams.get("token") !== "t1" || !req.headers.apikey) return json(res, 401, { message: "bad token" }); files.set(k, raw.length); blobs.set(k, raw); return json(res, 200, { Key: k }); }
  if (req.headers.authorization !== "Bearer jwt" || !req.headers.apikey) return json(res, 401, { message: "JWT invalid" });
  const body = raw.length && req.headers["content-type"]?.includes("json") ? JSON.parse(raw.toString()) : undefined;
  let m: RegExpExecArray | null;
  if ((m = /^\/rest\/v1\/(play_apps|play_developers|play_overrides)$/.exec(p))) {
    const t = m[1] === "play_apps" ? apps : m[1] === "play_overrides" ? overrides : devs;
    if (m[1] === "play_overrides" && req.method === "POST") { if (req.headers.authorization !== "Bearer jwt") return json(res, 403, { message: "RLS" }); const i = overrides.findIndex((r) => r.app_id === body.app_id); if (i >= 0) overrides[i] = { ...overrides[i], ...body }; else overrides.push({ ...body }); return json(res, 201, [overrides.find((r) => r.app_id === body.app_id)]); }
    if (req.method === "GET") return json(res, 200, t.filter((r) => match(r, url.searchParams)));
    if (req.method === "POST") { if (m[1] === "play_apps" && body.owner_id !== UID) return json(res, 403, { message: "RLS" }); t.push({ ...body }); return json(res, 201, [body]); }
    const hit = t.filter((r) => match(r, url.searchParams));
    if (req.method === "PATCH") { hit.forEach((r) => Object.assign(r, body)); return json(res, 200, hit); }
    if (req.method === "DELETE") { hit.forEach((r) => t.splice(t.indexOf(r), 1)); return json(res, 200, hit); }
  }
  if (req.method === "POST" && (m = /^\/storage\/v1\/object\/upload\/sign\/play-assets\/(.+)$/.exec(p))) return json(res, 200, { url: `/object/upload/sign/play-assets/${m[1]}?token=t1` });
  if (req.method === "PUT" && (m = /^\/storage\/v1\/object\/upload\/sign\/play-assets\/(.+)$/.exec(p))) { if (url.searchParams.get("token") !== "t1" || !req.headers.apikey) return json(res, 401, { message: "bad token" }); const k = decodeURIComponent(m[1]); files.set(k, raw.length); blobs.set(k, raw); return json(res, 200, { Key: k }); }
  if (req.method === "GET" && (m = /^\/storage\/v1\/object\/public\/play-assets\/(.+)$/.exec(p))) { const b = blobs.get(decodeURIComponent(m[1])); if (!b) return json(res, 404, { message: "not found" }); res.writeHead(206, { "Content-Range": `bytes 0-3/${b.length}` }); return res.end(b.subarray(0, 4)); }
  if (req.method === "POST" && p.startsWith("/storage/v1/object/list/")) { const pre = JSON.parse(raw.toString()).prefix; return json(res, 200, [...files].filter(([k]) => k.startsWith(pre + "/")).map(([k, s]) => ({ id: k, name: k.split("/").pop(), metadata: { size: s }, created_at: "now" }))); }
  if (req.method === "POST" && (m = /^\/storage\/v1\/object\/play-assets\/(.+)$/.exec(p))) { files.set(decodeURIComponent(m[1]), raw.length); blobs.set(decodeURIComponent(m[1]), raw); return json(res, 200, { Key: m[1] }); }
  if (req.method === "DELETE" && p === "/storage/v1/object/play-assets") { for (const k of body.prefixes) { files.delete(k); blobs.delete(k); } return json(res, 200, []); }
  json(res, 404, { message: `no route ${req.method} ${p}` });
});
await new Promise<void>((r) => fake.listen(0, r));
const fakeUrl = `http://127.0.0.1:${(fake.address() as any).port}`;
Object.assign(process.env, { APP_SOURCE_URL: `${fakeUrl}/fixture/StoreCatalog.kt`, SUPABASE_URL: fakeUrl, DEV_EMAIL: "dev@x.com", DEV_PASSWORD: "pw", MCP_API_KEY: "mcp-secret", ALLOW_INSECURE_ASSET_URL: "1" });
const { default: handler } = await import("../api/mcp.js");
const { default: oauth } = await import("../api/oauth.js");
const routes: Record<string, string> = { "/authorize": "authorize", "/token": "token", "/register": "register" };
const app = http.createServer((q, s) => {
  const u = new URL(q.url!, "http://x"); let r = routes[u.pathname];
  if (u.pathname.startsWith("/.well-known/oauth-protected-resource")) r = "protected-resource";
  if (u.pathname.startsWith("/.well-known/oauth-authorization-server")) r = "metadata";
  if (!r) return handler(q, s);
  u.searchParams.set("route", r); q.url = u.pathname + "?" + u.searchParams; return oauth(q, s);
});
await new Promise<void>((r) => app.listen(0, r));
const mcpUrl = new URL(`http://127.0.0.1:${(app.address() as any).port}/mcp`);

assert.equal((await fetch(mcpUrl, { method: "POST" })).status, 401);
assert.equal((await fetch(mcpUrl, { method: "POST", headers: { Authorization: "Bearer nope" } })).status, 401);

const client = new Client({ name: "t", version: "1" });
await client.connect(new StreamableHTTPClientTransport(mcpUrl, { requestInit: { headers: { Authorization: "Bearer mcp-secret" } } }));
const call = async (name: string, args: any = {}) => {
  const r: any = await client.callTool({ name, arguments: args }); const text = r.content[0].text;
  return { err: !!r.isError, text, data: r.isError ? null : JSON.parse(text) };
};
const apk = (n: number) => Buffer.concat([Buffer.from("PK"), Buffer.alloc(n, 2)]).toString("base64");
const png = Buffer.alloc(100, 3).toString("base64");
console.log("tools:", (await client.listTools()).tools.map((t) => t.name).join(", "));

let r = await call("whoami"); assert.equal(r.data.username, "mominx");

// create new app
r = await call("upload_release", { version: "v1.0.0", name: "Demo", package_name: "com.x.demo", whats_new: "First", apk: { base64: apk(1000) }, icon: { base64: png, content_type: "image/png" }, screenshots: [{ base64: png, content_type: "image/jpeg" }] });
assert(!r.err, r.text); assert.equal(r.data.created, true); const id = r.data.app.id; assert.equal(id, "com-x-demo");
assert.equal(r.data.app.developer, "MominX"); assert.equal(files.size, 3);
console.log("create ok:", id, r.data.app.apk_url.split("/").pop());

// duplicate package
r = await call("upload_release", { version: "v1.0.1", name: "Demo", package_name: "com.x.demo", apk: { base64: apk(10) } }); assert(r.err && /already exists/.test(r.text));
// not an APK, nothing left behind
r = await call("upload_release", { app_id: id, version: "v2", apk: { base64: Buffer.from("hello").toString("base64") } }); assert(r.err && /not an APK/.test(r.text)); assert.equal(files.size, 3);

// new version via URL; old APK removed
const oldApk = apps[0].apk_download_url;
r = await call("upload_release", { app_id: id, version: "v1.1.0", whats_new: "Faster", apk: { url: `${fakeUrl}/dl/app.apk` } });
assert(!r.err, r.text); assert.equal(r.data.created, false); assert.equal(r.data.app.version, "v1.1.0"); assert.notEqual(r.data.app.apk_url, oldApk);
assert.equal(files.size, 3, "old APK deleted, new one stored");
console.log("new version ok:", r.data.app.version, r.data.app.apk_size_bytes, "B");

// update listing + append notes + replace screenshots
r = await call("update_release", { app_id: id, summary: "Great app", append_whats_new: "Bug fixes", screenshots: [{ base64: png, content_type: "image/png" }, { base64: png, content_type: "image/png" }] });
assert(!r.err, r.text); assert.equal(r.data.app.summary, "Great app"); assert.equal(r.data.app.whats_new, "Faster\nBug fixes"); assert.equal(r.data.app.screenshots.length, 2); assert.equal(files.size, 4);
console.log("update ok:", JSON.stringify(r.data.changed));

// file safety
r = await call("list_files"); assert.equal(r.data.length, 4);
r = await call("delete_file", { name: r.data[0].name }); assert(r.err && /Still used/.test(r.text), r.text);
files.set(`uploads/${UID}/stray.png`, 5); r = await call("delete_file", { name: "stray.png" }); assert(!r.err); 

// someone else's app is untouchable
apps.push({ id: "other", owner_id: "uid-other", name: "Other" });
r = await call("update_release", { app_id: "other", summary: "hack" }); assert(r.err && /No app/.test(r.text));
r = await call("delete_release", { app_id: "other", confirm: "other" }); assert(r.err); assert(apps.some((a) => a.id === "other"));

// delete safety
r = await call("delete_release", { app_id: id, confirm: "yes" }); assert(r.err && /Not deleted/.test(r.text)); assert(apps.some((a) => a.id === id));
r = await call("delete_release", { app_id: id, confirm: id }); assert(!r.err, r.text); assert(!apps.some((a) => a.id === id)); assert.equal(files.size, 0);
console.log("delete ok:", r.text.replace(/\s+/g, " "));
assert.equal(logins, 1, "session reused across calls");


// ---- curation: real app tags / descriptions / spotlight ----
r = await call("list_real_apps"); assert(!r.err, r.text);
assert(r.data.length >= 20, `parsed ${r.data.length} built-ins`);
const die = r.data.find((a: any) => a.id === "dieforwin");
assert(die && die.featured && die.featured_badge === "MAJOR UPDATE" && die.tags.includes("FPS") && die.featured_colors.length === 3 && /^#[0-9A-F]{6}$/.test(die.featured_colors[0]), JSON.stringify(die));
assert.equal(die.tab, "games");
console.log("parsed", r.data.length, "built-in apps; featured:", r.data.filter((a: any) => a.featured).map((a: any) => a.id).join(","));

r = await call("update_real_app", { app_id: "dieforwin", tags: ["FPS", "LAN", "Bots"], summary: "New summary", featured_headline: "Fresh headline", featured_colors: ["#111111", "#2A2A2A"] });
assert(!r.err, r.text); assert.equal(r.data.now.summary, "New summary"); assert.deepEqual(r.data.now.tags, ["FPS", "LAN", "Bots"]); assert.equal(r.data.now.featured_badge, "MAJOR UPDATE", "untouched fields keep default");
assert.equal(overrides.length, 1);
r = await call("update_real_app", { app_id: "dieforwin", hidden: true }); assert(!r.err); assert.equal(overrides[0].summary, "New summary", "earlier edits kept"); assert.equal(overrides[0].hidden, true);
r = await call("update_real_app", { app_id: "dieforwin", hidden: false, clear_fields: ["summary"] }); assert.equal(r.data.now.summary, die.summary, "cleared back to default");
r = await call("update_real_app", { app_id: "nope-app", tags: ["x"] }); assert(r.err && /Unknown app/.test(r.text));
r = await call("update_real_app", { app_id: "dieforwin", featured_colors: ["red", "blue"] }); assert(r.err);

r = await call("set_spotlight", { tab: "games", items: [{ app_id: "jetstrike", badge: "NEW", headline: "Dogfight", colors: ["#0F172A", "#1E3A5F"] }, { app_id: "dieforwin" }] });
assert(!r.err, r.text); assert.deepEqual(r.data.featured, ["jetstrike", "dieforwin"]);
r = await call("list_real_apps", { only_featured: true });
const feat = r.data.filter((a: any) => a.tab === "games").map((a: any) => a.id);
assert.deepEqual(feat, ["jetstrike", "dieforwin"], "only the chosen games are featured, in order");
assert(r.data.filter((a: any) => a.tab === "apps").length > 0, "apps tab spotlight untouched");
r = await call("reset_real_app", { app_id: "jetstrike" }); assert(!r.err && r.data.had_overrides);
console.log("curation ok");

// ---- smart update (.xpatch) for developer apps ----
const sha = (b: Buffer) => createHash("sha256").update(b).digest("hex");
const mkApk = (fill: number, n = 4000) => Buffer.concat([Buffer.from("PK"), Buffer.alloc(n, fill)]);
const apkA = mkApk(1), apkB = mkApk(2);
const patchBytes = gzipSync(Buffer.from("fake patch payload ".repeat(20)));
const manifest = (over: any = {}) => ({ format: "XPATCH01", versionTag: "v4.1.0", toSha256: sha(apkB), fullSize: apkB.length, patches: [{ fromTag: "v4.0.0", fromSha256: sha(apkA), patchFile: "XcluicePlay-delta.xpatch", patchSize: patchBytes.length, patchSha256: sha(patchBytes), ...over }] });
const b64 = (b: Buffer) => b.toString("base64");

r = await call("upload_release", { version: "v4.0.0", name: "Smart", package_name: "com.x.smart", apk: { base64: b64(apkA) } });
assert(!r.err, r.text); assert.equal(r.data.smart_update, false); const sid = r.data.app.id;

// new version with a matching patch -> smart_update on, manifest rewritten to sit beside the stored patch
r = await call("upload_release", { app_id: sid, version: "v4.1.0", apk: { base64: b64(apkB) }, delta: { manifest: manifest(), patch: { base64: b64(patchBytes) } } });
assert(!r.err, r.text); assert.equal(r.data.smart_update, true); assert.equal(r.data.delta_checked_against_apk, true);
const row = apps.find((a) => a.id === sid);
assert(row.delta_manifest_url && row.delta_patch_url);
const mPath = decodeURIComponent(row.delta_manifest_url.split("/play-assets/")[1]), pPath = decodeURIComponent(row.delta_patch_url.split("/play-assets/")[1]);
assert.equal(mPath.split("/").slice(0, -1).join("/"), pPath.split("/").slice(0, -1).join("/"), "manifest and patch share a folder (app resolves patch next to manifest)");
const stored = JSON.parse(blobs.get(mPath)!.toString()); assert.equal(stored.patches[0].patchFile, pPath.split("/").pop());
assert(files.has(mPath) && files.has(pPath));
console.log("xpatch ok:", stored.patches[0].patchFile, `${patchBytes.length}B patch for ${apkB.length}B apk`);

// wrong APK hash / wrong size / not gzip are rejected and leave nothing behind
const before = files.size;
r = await call("upload_release", { app_id: sid, version: "v4.2.0", apk: { base64: b64(mkApk(3)) }, delta: { manifest: manifest(), patch: { base64: b64(patchBytes) } } });
assert(r.err && /does not match the APK/.test(r.text), r.text); assert.equal(files.size, before, "nothing stored on failure"); assert.equal(apps.find((a) => a.id === sid).version_tag, "v4.1.0");
r = await call("update_release", { app_id: sid, delta: { manifest: manifest({ patchSize: 5 }), patch: { base64: b64(patchBytes) } } }); assert(r.err && /patchSize/.test(r.text)); assert.equal(files.size, before);
r = await call("update_release", { app_id: sid, delta: { manifest: manifest(), patch: { base64: b64(Buffer.from("plain text")) } } }); assert(r.err && /not an .xpatch/.test(r.text)); assert.equal(files.size, before);
r = await call("update_release", { app_id: sid, delta: { manifest: { ...manifest(), format: "nope" }, patch: { base64: b64(patchBytes) } } }); assert(r.err && /XPATCH01/.test(r.text));

// delta via the direct-upload link path (APK + patch never pass through the server body)
const lk = await call("get_upload_url", { kind: "patch" });
await fetch(lk.data.upload_url, { method: "PUT", headers: { apikey: lk.data.apikey }, body: patchBytes });
const lkApk = await call("get_upload_url", { kind: "apk" });
await fetch(lkApk.data.upload_url, { method: "PUT", headers: { apikey: lkApk.data.apikey }, body: apkB });
r = await call("upload_release", { app_id: sid, version: "v4.1.1", apk: { url: lkApk.data.public_url }, delta: { manifest: JSON.stringify(manifest()), patch: { url: lk.data.public_url } } });
assert(!r.err, r.text); assert.equal(r.data.smart_update, true); assert.equal(r.data.delta_checked_against_apk, true, "hash checked even for link uploads");
assert(!files.has(mPath) && !files.has(pPath), "old patch + manifest cleaned up");

// shipping a new APK without a patch clears the old (now wrong) one
const oldDelta = apps.find((a) => a.id === sid).delta_patch_url;
r = await call("upload_release", { app_id: sid, version: "v4.2.0", apk: { base64: b64(mkApk(9)) } });
assert(!r.err, r.text); assert.equal(r.data.smart_update, false); assert.equal(apps.find((a) => a.id === sid).delta_manifest_url, "");
assert(!files.has(decodeURIComponent(oldDelta.split("/play-assets/")[1])), "stale patch removed");

// delete removes everything including delta files
r = await call("upload_release", { app_id: sid, version: "v4.3.0", apk: { base64: b64(apkB) }, delta: { manifest: manifest(), patch: { base64: b64(patchBytes) } } }); assert(!r.err, r.text);
r = await call("delete_release", { app_id: sid, confirm: sid }); assert(!r.err, r.text);
assert.equal([...files.keys()].filter((k) => k.includes("manifest_") || k.includes("patch_")).length, 0, "delta files deleted with the app");
console.log("smart-update flow ok");

// ---- direct upload: get link -> PUT file -> upload_release with the public url ----
r = await call("get_upload_url", { kind: "apk", filename_hint: "v3" });
assert(!r.err, r.text); assert.match(r.data.upload_url, /token=t1/); assert(r.data.apikey);
const bigApk = Buffer.concat([Buffer.from("PK"), Buffer.alloc(5 * 1024 * 1024, 9)]);
let put = await fetch(r.data.upload_url, { method: "PUT", headers: { apikey: r.data.apikey, "Content-Type": r.data.content_type }, body: bigApk });
assert.equal(put.status, 200);
// not uploaded yet -> clear error
let missing = await call("get_upload_url", {}); 
let nf = await call("upload_release", { version: "v3.0.0", name: "Big", package_name: "com.x.big", apk: { url: missing.data.public_url } });
assert(nf.err && /not found/.test(nf.text), nf.text);
let big = await call("upload_release", { version: "v3.0.0", name: "Big", package_name: "com.x.big", apk: { url: r.data.public_url } });
assert(!big.err, big.text); assert.equal(big.data.app.apk_size_bytes, bigApk.length); assert.equal(big.data.app.apk_url, r.data.public_url);
// a non-apk uploaded via the link is rejected
const junk = await call("get_upload_url", {}); await fetch(junk.data.upload_url, { method: "PUT", headers: { apikey: junk.data.apikey }, body: Buffer.from("not an apk file") });
let rej = await call("upload_release", { app_id: big.data.app.id, version: "v3.0.1", apk: { url: junk.data.public_url } }); assert(rej.err && /not an APK/.test(rej.text));
assert(apps.find((a) => a.id === big.data.app.id).version_tag === "v3.0.0", "failed release changed nothing");
console.log("direct upload ok:", (bigApk.length / 1048576).toFixed(1), "MB via signed link");

// ---- OAuth (what Gemini does) ----

const origin = mcpUrl.origin;
const ch = await fetch(mcpUrl, { method: "POST" });
assert.equal(ch.status, 401);
assert.match(ch.headers.get("www-authenticate")!, /resource_metadata=".*\/\.well-known\/oauth-protected-resource"/);
const prm: any = await (await fetch(`${origin}/.well-known/oauth-protected-resource`)).json();
assert.equal(prm.authorization_servers[0], origin);
const meta: any = await (await fetch(`${origin}/.well-known/oauth-authorization-server`)).json();
assert(meta.code_challenge_methods_supported.includes("S256") && meta.registration_endpoint.endsWith("/register"));

const redirect = "https://gemini.example/callback";
const reg: any = await (await fetch(meta.registration_endpoint, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ redirect_uris: [redirect], client_name: "Gemini" }) })).json();
assert(reg.client_id);
const bad = await fetch(meta.registration_endpoint, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ redirect_uris: ["http://evil.com/cb"] }) });
assert.equal(bad.status, 400, "non-https redirect refused");

const verifier = randomBytes(32).toString("base64url");
const authQ = new URLSearchParams({ response_type: "code", client_id: reg.client_id, redirect_uri: redirect, state: "xyz", code_challenge: createHash("sha256").update(verifier).digest("base64url"), code_challenge_method: "S256" });
const page = await fetch(`${meta.authorization_endpoint}?${authQ}`);
assert.equal(page.status, 200); assert.match(await page.text(), /Allow access/);
// unregistered redirect is never followed
const evil = await fetch(`${meta.authorization_endpoint}?${new URLSearchParams({ ...Object.fromEntries(authQ), redirect_uri: "https://evil.example/cb" })}`, { redirect: "manual" });
assert.equal(evil.status, 400);
// wrong key
const form = (key: string) => new URLSearchParams({ ...Object.fromEntries(authQ), key });
let a = await fetch(meta.authorization_endpoint, { method: "POST", body: form("wrong"), redirect: "manual", headers: { "Content-Type": "application/x-www-form-urlencoded" } });
assert.equal(a.status, 401);
// right key -> redirect with code + state
a = await fetch(meta.authorization_endpoint, { method: "POST", body: form("mcp-secret"), redirect: "manual", headers: { "Content-Type": "application/x-www-form-urlencoded" } });
assert.equal(a.status, 302); const loc = new URL(a.headers.get("location")!);
assert.equal(loc.origin + loc.pathname, redirect); assert.equal(loc.searchParams.get("state"), "xyz");
const code = loc.searchParams.get("code")!;
const tok = (extra: Record<string, string>) => fetch(meta.token_endpoint, { method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" }, body: new URLSearchParams({ client_id: reg.client_id, ...extra }) });
assert.equal((await tok({ grant_type: "authorization_code", code, redirect_uri: redirect, code_verifier: "wrong" + verifier })).status, 400, "bad PKCE");
const t: any = await (await tok({ grant_type: "authorization_code", code, redirect_uri: redirect, code_verifier: verifier })).json();
assert(t.access_token && t.refresh_token && t.token_type === "Bearer");
const r2: any = await (await tok({ grant_type: "refresh_token", refresh_token: t.refresh_token })).json();
assert(r2.access_token);
assert.equal((await tok({ grant_type: "refresh_token", refresh_token: t.access_token })).status, 400, "access token is not a refresh token");

// the OAuth token works on the MCP endpoint, a tampered one does not
const oc = new Client({ name: "gemini", version: "1" });
await oc.connect(new StreamableHTTPClientTransport(mcpUrl, { requestInit: { headers: { Authorization: `Bearer ${r2.access_token}` } } }));
const who: any = await oc.callTool({ name: "whoami", arguments: {} });
assert.match(who.content[0].text, /mominx/); await oc.close();
assert.equal((await fetch(mcpUrl, { method: "POST", headers: { Authorization: `Bearer ${t.access_token}x` } })).status, 401);
console.log("oauth ok: discovery, DCR, consent, PKCE, token, refresh, mcp call");

await client.close(); app.close(); fake.close(); console.log("ALL PASSED");
