// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash live-location server: only RideScreen AA's "share my ride live" part of its telemetry Worker
// (telemetry/src/live.js). No pings, no crash reports, no IPs stored.
import { handleLive, cleanupLive } from "./live.js";

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/") {
      return new Response("MotoDash live location\n", { headers: { "content-type": "text/plain; charset=utf-8" } });
    }
    if (url.pathname.startsWith("/v1/live") || url.pathname.startsWith("/l/")) {
      const res = await handleLive(request, env, url);
      if (res) return res;
    }
    return new Response("not found", { status: 404 });
  },

  async scheduled(event, env, ctx) {
    ctx.waitUntil(cleanupLive(env).catch((e) => console.log("live cleanup", e && e.stack)));
  },
};
