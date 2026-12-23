import type { IncomingMessage, ServerResponse } from "node:http";
import { StreamableHTTPServerTransport } from "@modelcontextprotocol/sdk/server/streamableHttp.js";
import { buildServer } from "../lib/server.js";
import { bearerOk, issuer } from "../lib/oauth.js";

function send(res: ServerResponse, status: number, body: unknown, headers: Record<string, string> = {}) {
  res.writeHead(status, { "Content-Type": "application/json", ...headers });
  res.end(JSON.stringify(body));
}

async function readBody(req: IncomingMessage): Promise<unknown> {
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const c of req) {
    size += (c as Buffer).length;
    if (size > 40 * 1024 * 1024) throw new Error("Request too large");
    chunks.push(c as Buffer);
  }
  const raw = Buffer.concat(chunks).toString("utf8");
  return raw ? JSON.parse(raw) : undefined;
}

export default async function handler(req: IncomingMessage, res: ServerResponse) {
  if (!process.env.MCP_API_KEY) return send(res, 503, { error: "Server is not configured (MCP_API_KEY missing)" });
  if (!bearerOk(req)) return send(res, 401, { error: "Unauthorized" }, { "WWW-Authenticate": `Bearer resource_metadata="${issuer(req)}/.well-known/oauth-protected-resource"` });
  if (req.method !== "POST") {
    // Stateless server: no SSE stream or sessions.
    return send(res, 405, { jsonrpc: "2.0", error: { code: -32000, message: "Use POST" }, id: null }, { Allow: "POST" });
  }
  try {
    const body = await readBody(req);
    const server = buildServer();
    const transport = new StreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
    res.on("close", () => {
      transport.close();
      server.close();
    });
    await server.connect(transport);
    await transport.handleRequest(req, res, body);
  } catch (e) {
    if (!res.headersSent) send(res, 500, { jsonrpc: "2.0", error: { code: -32603, message: (e as Error).message }, id: null });
  }
}
