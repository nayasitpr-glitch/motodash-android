-- SPDX-License-Identifier: AGPL-3.0-or-later
-- MotoDash live-location links (src/live.js), from RideScreen AA's telemetry/migrations 0001 (rate) and 0003 (live).
CREATE TABLE live (
  id TEXT PRIMARY KEY,
  token_hash TEXT NOT NULL,
  name TEXT,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  ended_at INTEGER,
  lat REAL,
  lon REAL,
  spd INTEGER,
  last_ts INTEGER,
  last_update INTEGER
);
CREATE TABLE live_points (
  id TEXT NOT NULL,
  ts INTEGER NOT NULL,
  lat REAL NOT NULL,
  lon REAL NOT NULL
);
CREATE INDEX live_points_id ON live_points(id, ts);
-- Abuse guard without storing IPs: a global count of new links per hour.
CREATE TABLE rate (
  key TEXT NOT NULL,
  bucket INTEGER NOT NULL,
  n INTEGER NOT NULL,
  PRIMARY KEY (key, bucket)
);
