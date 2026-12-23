import http from "node:http";
import assert from "node:assert/strict";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";

// ---- fake Supabase (auth + PostgREST + Storage, with the same owner rule as RLS) ----
const UID = "uid-mominx";
const apps: any[] = [];
const devs = [{ id: UID, username: "mominx", company_name: "MominX", logo_url: "" }];
const files = new Map<string, number>();
let logins = 0;
const json = (res: http.ServerResponse, code: number, b?: unknown) => { res.writeHead(code, { "Content-Type": "application/json" }); res.end(b === undefined ? "" : JSON.stringify(b)); };
const match = (row: any, q: URLSearchParams) => [...q].every(([k, v]) => !v.startsWith("eq.") || String(row[k]) === decodeURIComponent(v.slice(3)));
const fake = http.createServer(async (req, res) => {
  const url = new URL(req.url!, "http://x"); const p = url.pathname;
  const chunks: Buffer[] = []; for await (const c of req) chunks.push(c as Buffer); const raw = Buffer.concat(chunks);
  if (p === "/dl/app.apk") { res.writeHead(200); return res.end(Buffer.concat([Buffer.from("PK"), Buffer.alloc(3000, 1)])); }
  if (p === "/auth/v1/token") {
    const b = JSON.parse(raw.toString()); logins++;
    if (url.searchParams.get("grant_type") === "password" && b.password !== "pw") return json(res, 400, { error_description: "Invalid login credentials" });
    return json(res, 200, { access_token: "jwt", refresh_token: "r", expires_in: 3600, user: { id: UID } });
  }
  if (req.headers.authorization !== "Bearer jwt" || !req.headers.apikey) return json(res, 401, { message: "JWT invalid" });
  const body = raw.length && req.headers["content-type"]?.includes("json") ? JSON.parse(raw.toString()) : undefined;
  let m: RegExpExecArray | null;
  if ((m = /^\/rest\/v1\/(play_apps|play_developers)$/.exec(p))) {
    const t = m[1] === "play_apps" ? apps : devs;
    if (req.method === "GET") return json(res, 200, t.filter((r) => match(r, url.searchParams)));
    if (req.method === "POST") { if (body.owner_id !== UID) return json(res, 403, { message: "RLS" }); t.push({ ...body }); return json(res, 201, [body]); }
    const hit = t.filter((r) => match(r, url.searchParams));
    if (req.method === "PATCH") { hit.forEach((r) => Object.assign(r, body)); return json(res, 200, hit); }
    if (req.method === "DELETE") { hit.forEach((r) => t.splice(t.indexOf(r), 1)); return json(res, 200, hit); }
  }
  if (req.method === "POST" && p.startsWith("/storage/v1/object/list/")) { const pre = JSON.parse(raw.toString()).prefix; return json(res, 200, [...files].filter(([k]) => k.startsWith(pre + "/")).map(([k, s]) => ({ id: k, name: k.split("/").pop(), metadata: { size: s }, created_at: "now" }))); }
  if (req.method === "POST" && (m = /^\/storage\/v1\/object\/play-assets\/(.+)$/.exec(p))) { files.set(decodeURIComponent(m[1]), raw.length); return json(res, 200, { Key: m[1] }); }
  if (req.method === "DELETE" && p === "/storage/v1/object/play-assets") { for (const k of body.prefixes) files.delete(k); return json(res, 200, []); }
  json(res, 404, { message: `no route ${req.method} ${p}` });
});
await new Promise<void>((r) => fake.listen(0, r));
const fakeUrl = `http://127.0.0.1:${(fake.address() as any).port}`;
Object.assign(process.env, { SUPABASE_URL: fakeUrl, DEV_EMAIL: "dev@x.com", DEV_PASSWORD: "pw", MCP_API_KEY: "mcp-secret", ALLOW_INSECURE_ASSET_URL: "1" });
const { default: handler } = await import("../api/mcp.js");
const app = http.createServer((q, s) => handler(q, s));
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

await client.close(); app.close(); fake.close(); console.log("ALL PASSED");
