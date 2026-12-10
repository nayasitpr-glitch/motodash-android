// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash live-location server: end-to-end test of src/index.js + src/live.js against the real schema,
// with Node's built-in SQLite standing in for Cloudflare D1. Run: npm test
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import worker from "../src/index.js";
import { cleanupLive } from "../src/live.js";

// The slice of the D1 API that live.js uses.
function fakeD1() {
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("../migrations/0001_live.sql", import.meta.url), "utf8"));
  const stmt = (sql, params = []) => ({
    bind: (...p) => stmt(sql, p),
    first: async () => db.prepare(sql).get(...params) ?? null,
    all: async () => ({ results: db.prepare(sql).all(...params) }),
    run: async () => db.prepare(sql).run(...params),
  });
  return { raw: db, prepare: (sql) => stmt(sql), batch: async (list) => Promise.all(list.map((s) => s.run())) };
}

const ORIGIN = "https://motodash-live.example.workers.dev";
const env = { DB: fakeD1() };
const call = (method, path, body, token) =>
  worker.fetch(new Request(ORIGIN + path, {
    method,
    headers: { "content-type": "application/json", ...(token ? { authorization: "Bearer " + token } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  }), env);

test("a link: start, positions, page, end, cleanup", async () => {
  const r = await call("POST", "/v1/live", { name: "ต้น" });
  assert.equal(r.status, 200);
  const { id, token, url } = await r.json();
  assert.match(id, /^[A-Za-z0-9]{12}$/);
  assert.equal(url, `${ORIGIN}/l/${id}`);

  assert.equal((await call("POST", `/v1/live/${id}`, { lat: 13.7, lon: 100.5 })).status, 404, "no token");
  assert.equal((await call("POST", `/v1/live/${id}`, { lat: 13.7, lon: 100.5 }, "wrong")).status, 404, "bad token");
  assert.equal((await call("POST", `/v1/live/${id}`, { lat: 95, lon: 100.5 }, token)).status, 400, "bad latitude");

  const u1 = await call("POST", `/v1/live/${id}`, { lat: 13.7466, lon: 100.5393, spd: 42 }, token);
  assert.deepEqual(Object.keys(await u1.json()).sort(), ["expiresAt", "ok"]);
  const u2 = await (await call("POST", `/v1/live/${id}`, { lat: 13.75, lon: 100.54, spd: 50 }, token)).json();
  assert.equal(u2.throttled, true, "a second point within 4 s is dropped");
  env.DB.raw.prepare("UPDATE live SET last_update = last_update - 5000 WHERE id = ?").run(id);
  await call("POST", `/v1/live/${id}`, { lat: 13.75, lon: 100.54, spd: 50, ts: Date.now() + 1 }, token);

  const pos = await (await call("GET", `/v1/live/${id}/pos`)).json();
  assert.equal(pos.name, "ต้น");
  assert.equal(pos.spd, 50);
  assert.equal(pos.ended, false);
  assert.equal(pos.trail.length, 2);

  const page = await call("GET", `/l/${id}`);
  const html = await page.text();
  assert.equal(page.status, 200);
  assert.match(html, /<html lang="th">/);
  assert.match(html, /Moto<b>Dash<\/b>/);
  assert.doesNotMatch(html, /RideScreen/);

  assert.equal((await call("POST", `/v1/live/${id}/end`, {}, token)).status, 200);
  assert.equal((await (await call("GET", `/v1/live/${id}/pos`)).json()).ended, true);
  assert.equal((await call("POST", `/v1/live/${id}`, { lat: 13.7, lon: 100.5 }, token)).status, 410, "after the end");

  // A day after it ended the link and its points are gone.
  env.DB.raw.prepare("UPDATE live SET ended_at = ? WHERE id = ?").run(Date.now() - 25 * 3_600_000, id);
  await cleanupLive(env);
  assert.equal((await call("GET", `/v1/live/${id}/pos`)).status, 404);
  assert.equal(env.DB.raw.prepare("SELECT COUNT(*) AS n FROM live_points").get().n, 0);
});

test("everything else is not found", async () => {
  assert.equal((await call("GET", "/")).status, 200);
  assert.equal((await call("GET", "/v1/ping")).status, 404);
  assert.equal((await call("GET", "/l/short")).status, 404);
  assert.equal((await call("GET", "/v1/live/AAAAAAAAAAAA/pos")).status, 404);
});
