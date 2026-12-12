/**
 * TRANSITX Edge Proxy Worker
 * Hosts the permanent https://transitx.shwetamalavi26.workers.dev URL and proxies
 * all requests, sessions, cookies, and SSE live GPS streams to the Java Spring Boot origin.
 */

async function timingSafeVerify(provided, expected) {
  if (!provided || !expected) return false;
  const encoder = new TextEncoder();
  const [aHash, bHash] = await Promise.all([
    crypto.subtle.digest("SHA-256", encoder.encode(provided)),
    crypto.subtle.digest("SHA-256", encoder.encode(expected)),
  ]);
  return crypto.subtle.timingSafeEqual(aHash, bHash);
}

function rewriteSetCookieDomain(headers) {
  const updated = new Headers();
  for (const [k, v] of headers.entries()) {
    if (k.toLowerCase() === "set-cookie") {
      // Strip upstream tunnel Domain attribute so cookies bind to transitx.<subdomain>.workers.dev
      const cleaned = v.replace(/;\s*domain=[^;]+/gi, "");
      updated.append("set-cookie", cleaned);
    } else {
      updated.append(k, v);
    }
  }
  return updated;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    // Health check endpoint
    if (url.pathname === "/_cf/health") {
      const originUrl = await env.TRANSITX_CONFIG.get("origin_url");
      return Response.json({
        ok: true,
        service: "transitx-worker",
        origin_configured: Boolean(originUrl),
        timestamp: new Date().toISOString(),
      });
    }

    // Authenticated origin update endpoint for local tunnel launcher
    if (url.pathname === "/_cf/set-origin" && request.method === "POST") {
      const authHeader = request.headers.get("Authorization") || "";
      const token = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
      const authorized = await timingSafeVerify(token, env.ORIGIN_ADMIN_KEY || "");
      if (!authorized) {
        console.error(JSON.stringify({ event: "origin_update_rejected", path: url.pathname }));
        return Response.json({ success: false, error: "Unauthorized" }, { status: 401 });
      }

      let body;
      try {
        body = await request.json();
      } catch {
        return Response.json({ success: false, error: "Invalid JSON body" }, { status: 400 });
      }

      const rawOrigin = typeof body?.origin_url === "string" ? body.origin_url.trim().replace(/\/+$/, "") : "";
      if (!rawOrigin.startsWith("https://")) {
        return Response.json({ success: false, error: "origin_url must start with https://" }, { status: 400 });
      }

      await env.TRANSITX_CONFIG.put("origin_url", rawOrigin);
      console.log(JSON.stringify({ event: "origin_updated", origin_url: rawOrigin }));
      return Response.json({ success: true, origin_url: rawOrigin });
    }

    const originBase = (await env.TRANSITX_CONFIG.get("origin_url"))?.trim().replace(/\/+$/, "");
    if (!originBase) {
      return new Response(
        "TRANSITX Spring Boot origin is not configured yet. Start the local server & tunnel launcher.",
        { status: 503, headers: { "Content-Type": "text/plain; charset=utf-8" } }
      );
    }

    const upstreamUrl = new URL(url.pathname + url.search, originBase);
    const forwardHeaders = new Headers(request.headers);
    forwardHeaders.set("Host", upstreamUrl.host);
    forwardHeaders.set("X-Forwarded-Host", url.host);
    forwardHeaders.set("X-Forwarded-Proto", "https");
    forwardHeaders.set("Origin", originBase);
    if (request.headers.has("Referer")) {
      forwardHeaders.set("Referer", request.headers.get("Referer").replace(url.origin, originBase));
    }

    const init = {
      method: request.method,
      headers: forwardHeaders,
      redirect: "manual",
    };
    if (request.method !== "GET" && request.method !== "HEAD") {
      init.body = request.body;
    }

    try {
      const upstreamResp = await fetch(upstreamUrl.toString(), init);
      const respHeaders = rewriteSetCookieDomain(upstreamResp.headers);

      const location = respHeaders.get("Location");
      if (location) {
        try {
          const locUrl = new URL(location, upstreamUrl);
          if (
            locUrl.host === upstreamUrl.host ||
            locUrl.host === "localhost:5000" ||
            locUrl.host === "127.0.0.1:5000"
          ) {
            respHeaders.set("Location", url.origin + locUrl.pathname + locUrl.search + locUrl.hash);
          }
        } catch {
          // Leave malformed Location header untouched
        }
      }

      console.log(JSON.stringify({
        event: "proxy_request",
        method: request.method,
        path: url.pathname,
        status: upstreamResp.status,
      }));

      return new Response(upstreamResp.body, {
        status: upstreamResp.status,
        statusText: upstreamResp.statusText,
        headers: respHeaders,
      });
    } catch (err) {
      console.error(JSON.stringify({
        event: "proxy_upstream_error",
        path: url.pathname,
        error: err instanceof Error ? err.message : String(err),
      }));
      return new Response(
        `<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>TRANSITX Offline</title></head>` +
        `<body style="font-family:system-ui,sans-serif;max-width:520px;margin:60px auto;padding:20px;color:#0f172a;">` +
        `<h2>TRANSITX Server Starting or Offline</h2>` +
        `<p>The Cloudflare Worker at <strong>${url.host}</strong> is live, but the Spring Boot + MySQL backend on the host PC is currently unreachable.</p>` +
        `<p>Ensure Spring Boot (:5000) and the Cloudflare Tunnel launcher are running on the host PC, then refresh this page.</p>` +
        `</body></html>`,
        { status: 502, headers: { "Content-Type": "text/html; charset=utf-8" } }
      );
    }
  },
};
