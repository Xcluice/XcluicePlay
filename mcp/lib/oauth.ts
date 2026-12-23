import { createHash, createHmac, timingSafeEqual } from "node:crypto";
import type { IncomingMessage } from "node:http";

// Stateless OAuth 2.1 (authorization code + PKCE). Everything is an HMAC-signed token,
// keyed from MCP_API_KEY, so no database is needed and rotating the key revokes all tokens.
const b64 = (b: Buffer | string) => Buffer.from(b).toString("base64url");
const secret = () => {
  const k = process.env.MCP_API_KEY;
  if (!k) throw new Error("MCP_API_KEY missing");
  return createHash("sha256").update("xcluiceplay-oauth:" + k).digest();
};

export function sign(payload: Record<string, unknown>, ttlSec: number): string {
  const body = b64(JSON.stringify({ ...payload, exp: Math.floor(Date.now() / 1000) + ttlSec }));
  return `${body}.${b64(createHmac("sha256", secret()).update(body).digest())}`;
}

export function verify(token: string | undefined, typ: string): Record<string, any> | null {
  if (!token) return null;
  const [body, sig] = token.split(".");
  if (!body || !sig) return null;
  const want = createHmac("sha256", secret()).update(body).digest();
  const got = Buffer.from(sig, "base64url");
  if (got.length !== want.length || !timingSafeEqual(got, want)) return null;
  try {
    const p = JSON.parse(Buffer.from(body, "base64url").toString("utf8"));
    return p.typ === typ && p.exp > Date.now() / 1000 ? p : null;
  } catch { return null; }
}

export const safeEq = (a: string, b: string) => {
  const x = Buffer.from(a), y = Buffer.from(b);
  return x.length === y.length && timingSafeEqual(x, y);
};

export const pkceOk = (verifier: string, challenge: string) =>
  safeEq(createHash("sha256").update(verifier).digest("base64url"), challenge);

export function issuer(req: IncomingMessage): string {
  if (process.env.PUBLIC_URL) return process.env.PUBLIC_URL.replace(/\/$/, "");
  const host = (req.headers["x-forwarded-host"] as string) || req.headers.host || "localhost";
  const proto = (req.headers["x-forwarded-proto"] as string) || (host.startsWith("127.") || host.startsWith("localhost") ? "http" : "https");
  return `${proto.split(",")[0]}://${host.split(",")[0]}`;
}

/** True for a valid OAuth access token or the raw MCP_API_KEY. */
export function bearerOk(req: IncomingMessage): boolean {
  const key = process.env.MCP_API_KEY;
  if (!key) return false;
  const m = /^Bearer (.+)$/.exec(req.headers.authorization || "");
  if (!m) return false;
  return safeEq(m[1], key) || !!verify(m[1], "access");
}
