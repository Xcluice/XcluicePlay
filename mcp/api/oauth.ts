import type { IncomingMessage, ServerResponse } from "node:http";
import { issuer, pkceOk, safeEq, sign, verify } from "../lib/oauth.js";

const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "*", "Access-Control-Allow-Methods": "GET, POST, OPTIONS" };
const ACCESS_TTL = 3600, REFRESH_TTL = 30 * 86400, CODE_TTL = 300;

function json(res: ServerResponse, status: number, body: unknown, extra: Record<string, string> = {}) {
  res.writeHead(status, { "Content-Type": "application/json", "Cache-Control": "no-store", ...CORS, ...extra });
  res.end(JSON.stringify(body));
}
const oerr = (res: ServerResponse, error: string, desc: string, status = 400) => json(res, status, { error, error_description: desc });

async function readParams(req: IncomingMessage): Promise<URLSearchParams> {
  const chunks: Buffer[] = [];
  let n = 0;
  for await (const c of req) { n += (c as Buffer).length; if (n > 1e6) throw new Error("too large"); chunks.push(c as Buffer); }
  const raw = Buffer.concat(chunks).toString("utf8");
  if ((req.headers["content-type"] || "").includes("json")) {
    const o = raw ? JSON.parse(raw) : {};
    return new URLSearchParams(Object.entries(o).map(([k, v]) => [k, typeof v === "string" ? v : JSON.stringify(v)]));
  }
  return new URLSearchParams(raw);
}

const esc = (s: string) => s.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]!));
const localhost = (u: URL) => u.hostname === "localhost" || u.hostname === "127.0.0.1" || u.hostname === "[::1]";

/** Resolve a client. Registered (DCR) clients are signed blobs; one optional static client comes from env. */
function findClient(clientId: string | null): { id: string; uris: string[] | null; secret?: string } | null {
  if (!clientId) return null;
  const sid = process.env.OAUTH_CLIENT_ID;
  if (sid && clientId === sid) return { id: sid, uris: null, secret: process.env.OAUTH_CLIENT_SECRET };
  const c = verify(clientId, "client");
  return c ? { id: clientId, uris: c.uris as string[] } : null;
}
function redirectAllowed(c: { uris: string[] | null }, uri: string): boolean {
  if (c.uris) return c.uris.includes(uri);
  try { const u = new URL(uri); return u.protocol === "https:" || (u.protocol === "http:" && localhost(u)); } catch { return false; }
}

const PAGE = (body: string) => `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Authorize · Xcluice Play MCP</title>
<link rel="icon" href="data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 64 64'%3E%3Crect width='64' height='64' rx='16' fill='%23111'/%3E%3Cpath d='M22 18l24 14-24 14z' fill='%23fff'/%3E%3C/svg%3E">
<style>
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
:root{color-scheme:dark}
body{margin:0;min-height:100vh;display:grid;place-items:center;background:#0b0b0b;color:#f2f2f2;font:16px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;padding:16px}
.card{width:100%;max-width:380px;background:#141414;border:1px solid #262626;border-radius:20px;padding:28px;animation:rise .6s cubic-bezier(.2,.8,.2,1) both}
.logo{width:56px;height:56px;border-radius:16px;background:#fff;display:grid;place-items:center;margin-bottom:18px;animation:pop .7s .15s cubic-bezier(.3,1.6,.5,1) both}
.logo svg{width:26px;height:26px;margin-left:3px}
h1{font-size:20px;margin:0 0 6px;animation:fade .6s .2s both}
p{margin:0 0 18px;color:#a3a3a3;font-size:14px;animation:fade .6s .3s both}
b{color:#fff}
input{width:100%;padding:13px 14px;border-radius:12px;border:1px solid #333;background:#0b0b0b;color:#fff;font:inherit;outline:none;transition:border-color .2s,box-shadow .2s;animation:fade .6s .4s both}
input:focus{border-color:#fff;box-shadow:0 0 0 3px #ffffff1f}
button{width:100%;margin-top:14px;padding:13px;border:0;border-radius:12px;background:#fff;color:#000;font:600 16px system-ui;cursor:pointer;transition:transform .15s,opacity .2s;animation:fade .6s .5s both}
button:active{transform:scale(.97)}
.err{color:#ff8a80;font-size:13px;margin:10px 0 0}
@keyframes rise{from{opacity:0;transform:translateY(24px) scale(.97)}to{opacity:1;transform:none}}
@keyframes pop{from{opacity:0;transform:scale(.4) rotate(-20deg)}to{opacity:1;transform:none}}
@keyframes fade{from{opacity:0;transform:translateY(8px)}to{opacity:1;transform:none}}
@media(prefers-reduced-motion:reduce){*{animation:none!important}}
</style></head><body><main class="card"><div class="logo"><svg viewBox="0 0 24 24"><path d="M4 2l18 10L4 22z" fill="#000"/></svg></div>${body}</main></body></html>`;

function consent(params: URLSearchParams, error = "") {
  const keep = ["response_type", "client_id", "redirect_uri", "state", "code_challenge", "code_challenge_method", "scope", "resource"];
  const hidden = keep.filter((k) => params.get(k)).map((k) => `<input type="hidden" name="${k}" value="${esc(params.get(k)!)}">`).join("");
  let host = "an app";
  try { host = new URL(params.get("redirect_uri")!).host; } catch {}
  return PAGE(`<h1>Connect to Xcluice Play</h1><p><b>${esc(host)}</b> wants to publish, update and delete apps on your Xcluice Play developer account. Enter your access key to allow it.</p>
<form method="post" action="/authorize">${hidden}<input type="password" name="key" placeholder="Access key" autocomplete="current-password" autofocus required>
${error ? `<div class="err">${esc(error)}</div>` : ""}<button type="submit">Allow access</button></form>`);
}

export default async function handler(req: IncomingMessage, res: ServerResponse) {
  const url = new URL(req.url || "/", "http://x");
  const route = url.searchParams.get("route");
  const base = issuer(req);
  if (req.method === "OPTIONS") { res.writeHead(204, CORS); return res.end(); }
  if (!process.env.MCP_API_KEY) return oerr(res, "server_error", "Server is not configured", 503);

  try {
    if (route === "protected-resource") {
      return json(res, 200, { resource: `${base}/mcp`, authorization_servers: [base], bearer_methods_supported: ["header"], resource_name: "Xcluice Play developer MCP" });
    }
    if (route === "metadata") {
      return json(res, 200, {
        issuer: base, authorization_endpoint: `${base}/authorize`, token_endpoint: `${base}/token`, registration_endpoint: `${base}/register`,
        response_types_supported: ["code"], grant_types_supported: ["authorization_code", "refresh_token"],
        code_challenge_methods_supported: ["S256"], token_endpoint_auth_methods_supported: ["none", "client_secret_post", "client_secret_basic"],
        scopes_supported: ["mcp"],
      });
    }
    if (route === "register" && req.method === "POST") {
      const p = await readParams(req);
      let uris: string[] = [];
      try { uris = JSON.parse(p.get("redirect_uris") || "[]"); } catch {}
      if (!Array.isArray(uris) || !uris.length || uris.length > 10) return oerr(res, "invalid_redirect_uri", "redirect_uris required");
      for (const u of uris) { try { const x = new URL(u); if (x.protocol !== "https:" && !(x.protocol === "http:" && localhost(x))) throw 0; } catch { return oerr(res, "invalid_redirect_uri", `Bad redirect uri: ${u}`); } }
      return json(res, 201, {
        client_id: sign({ typ: "client", uris }, 365 * 86400), client_name: p.get("client_name") || "MCP client",
        redirect_uris: uris, grant_types: ["authorization_code", "refresh_token"], response_types: ["code"],
        token_endpoint_auth_method: "none", client_id_issued_at: Math.floor(Date.now() / 1000),
      });
    }
    if (route === "authorize") {
      const p = req.method === "POST" ? await readParams(req) : url.searchParams;
      const client = findClient(p.get("client_id"));
      const ru = p.get("redirect_uri") || "";
      // Never redirect to an unverified URI: show errors on the page instead.
      if (!client) return (res.writeHead(400, { "Content-Type": "text/html" }), res.end(PAGE("<h1>Unknown app</h1><p>This client is not registered.</p>")));
      if (!redirectAllowed(client, ru)) return (res.writeHead(400, { "Content-Type": "text/html" }), res.end(PAGE("<h1>Bad redirect</h1><p>That redirect address is not allowed.</p>")));
      const back = (q: Record<string, string>) => { const u = new URL(ru); for (const [k, v] of Object.entries(q)) u.searchParams.set(k, v); if (p.get("state")) u.searchParams.set("state", p.get("state")!); res.writeHead(302, { Location: u.toString(), "Cache-Control": "no-store" }); res.end(); };
      if (p.get("response_type") !== "code") return back({ error: "unsupported_response_type" });
      if (p.get("code_challenge") && p.get("code_challenge_method") !== "S256") return back({ error: "invalid_request", error_description: "S256 required" });
      if (!client.secret && !p.get("code_challenge")) return back({ error: "invalid_request", error_description: "PKCE code_challenge required" });
      if (req.method === "GET") { res.writeHead(200, { "Content-Type": "text/html", "Cache-Control": "no-store", "X-Frame-Options": "DENY" }); return res.end(consent(p)); }
      if (!safeEq(p.get("key") || "", process.env.MCP_API_KEY!)) { res.writeHead(401, { "Content-Type": "text/html", "Cache-Control": "no-store", "X-Frame-Options": "DENY" }); return res.end(consent(p, "That key is not right.")); }
      const code = sign({ typ: "code", cid: client.id, ru, cc: p.get("code_challenge") || "" }, CODE_TTL);
      return back({ code });
    }
    if (route === "token" && req.method === "POST") {
      const p = await readParams(req);
      let cid = p.get("client_id"), csec = p.get("client_secret");
      const basic = /^Basic (.+)$/.exec(req.headers.authorization || "");
      if (basic) { const [a, ...b] = Buffer.from(basic[1], "base64").toString().split(":"); cid = decodeURIComponent(a); csec = decodeURIComponent(b.join(":")); }
      const client = findClient(cid);
      if (!client) return oerr(res, "invalid_client", "Unknown client", 401);
      if (client.secret && !safeEq(csec || "", client.secret)) return oerr(res, "invalid_client", "Bad client secret", 401);
      const issue = () => json(res, 200, {
        access_token: sign({ typ: "access", cid: client.id }, ACCESS_TTL), token_type: "Bearer", expires_in: ACCESS_TTL,
        refresh_token: sign({ typ: "refresh", cid: client.id }, REFRESH_TTL), scope: "mcp",
      });
      const grant = p.get("grant_type");
      if (grant === "authorization_code") {
        const c = verify(p.get("code") || "", "code");
        if (!c || c.cid !== client.id) return oerr(res, "invalid_grant", "Invalid or expired code");
        if (c.ru !== p.get("redirect_uri")) return oerr(res, "invalid_grant", "redirect_uri mismatch");
        if (c.cc && !pkceOk(p.get("code_verifier") || "", c.cc)) return oerr(res, "invalid_grant", "PKCE verification failed");
        if (!c.cc && !client.secret) return oerr(res, "invalid_grant", "PKCE required");
        return issue();
      }
      if (grant === "refresh_token") {
        const r = verify(p.get("refresh_token") || "", "refresh");
        if (!r || r.cid !== client.id) return oerr(res, "invalid_grant", "Invalid or expired refresh token");
        return issue();
      }
      return oerr(res, "unsupported_grant_type", "Use authorization_code or refresh_token");
    }
    return oerr(res, "invalid_request", "Unknown route", 404);
  } catch (e) {
    return oerr(res, "server_error", (e as Error).message, 500);
  }
}
