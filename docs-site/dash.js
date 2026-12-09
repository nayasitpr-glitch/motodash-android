// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash web preview: the four "My dashboard" styles drawn in the browser.
// A line-by-line port of MyDashView.onDraw() in app/src/main/java/dev/zanderp/opencfmoto/MyDash.kt
// (same 800×416 panel space, sizes, colours and demo-ride formula), so the page shows what the app
// draws. If you change MyDash.kt, change this too.
(function () {
  'use strict';

  var W = 800, H = 416;
  var SAFE_BOTTOM = 326, SAFE_RIGHT_X = 676, SAFE_RIGHT_BOTTOM = 284;
  var FRAME_MS = 66;
  var RED = '#FF4D5E';
  var DIGITS = '"MD Archivo Black", "Noto Sans Thai", "Leelawadee UI", sans-serif';
  var LABELS = '"MD Archivo SemiBold", "Noto Sans Thai", "Leelawadee UI", sans-serif';

  // Thai labels from app/src/main/res/values-th/mydash_strings.xml (what a Thai phone shows).
  var L = {
    trip: 'ระยะทริป', max: 'สูงสุด', avg: 'เฉลี่ย', time: 'เวลาวิ่ง',
    heading: 'ทิศทาง', alt: 'ความสูง', strip: 'แถบสถานะของรถ (ถูกบัง)'
  };

  // ── demo ride (MyDashGps.stepDemo) ───────────────────────────────────────────────────────────
  var gps = { speedKmh: 0, maxKmh: 0, distM: 0, movingSec: 0, heading: null, altitude: null, lastMs: 0 };

  function stepDemo(nowMs) {
    var dt = gps.lastMs === 0 ? 0 : (nowMs - gps.lastMs) / 1000;
    gps.lastMs = nowMs;
    if (dt <= 0 || dt > 1) return;
    var t = nowMs / 1000;
    var s = Math.max(0, 62 + 48 * Math.sin(t / 6) + 14 * Math.sin(t / 1.7));
    gps.speedKmh = s;
    gps.maxKmh = Math.max(gps.maxKmh, s);
    if (s > 3) { gps.distM += s / 3.6 * dt; gps.movingSec += dt; }
    gps.heading = (((gps.heading == null ? 40 : gps.heading) + Math.sin(t / 4) * 25 * dt) + 360) % 360;
    gps.altitude = (gps.altitude == null ? 12 : gps.altitude) + Math.sin(t / 9) * dt;
  }

  function avgKmh() { return gps.movingSec > 5 ? gps.distM / gps.movingSec * 3.6 : 0; }

  // ── palette (MyDashView.palette) ─────────────────────────────────────────────────────────────
  function palette(style, night) {
    var acc = {
      analog: night ? '#FF8A1F' : '#B94F00',
      vfd: night ? '#38F2C8' : '#00806A',
      cockpit: night ? '#7CC4FF' : '#0B5FA8'
    }[style] || (night ? '#EAF2EE' : '#0B0F0D');
    return night
      ? { bg: '#05080A', ink: '#EAF2EE', dim: '#8B9892', line: 'rgba(255,255,255,0.18)', acc: acc }
      : { bg: '#EEF1EE', ink: '#0B0F0D', dim: '#47524D', line: 'rgba(0,0,0,0.18)', acc: acc };
  }

  function pad2(n) { return (n < 10 ? '0' : '') + n; }
  function round(v) { return Math.round(v); }

  function Dash(canvas) {
    this.c = canvas;
    this.g = canvas.getContext('2d');
    this.style = 'vfd';
    this.night = true;
    this.strip = true;
    this.shown = 0;
    this.compass = 0;
    this.battery = -1;
    this.s = 1;
    var self = this;
    if (navigator.getBattery) {
      navigator.getBattery().then(function (b) {
        var upd = function () { self.battery = Math.round(b.level * 100); };
        upd(); b.addEventListener('levelchange', upd);
      }).catch(function () {});
    }
  }

  Dash.prototype.text = function (s, x, y, size, color, family, align, glow) {
    var g = this.g;
    g.save();
    g.font = size + 'px ' + family;
    g.fillStyle = color;
    g.textAlign = align || 'left';
    g.textBaseline = 'alphabetic';
    // shadowBlur ignores the canvas transform, so scale it like the drawing (Skia radius → blur ≈ 1.15r + 1)
    if (glow) { g.shadowColor = color; g.shadowBlur = (size * 0.12 * 1.15 + 1) * this.s; }
    g.fillText(s, x, y);
    var w = g.measureText(s).width;
    g.restore();
    return w;
  };

  Dash.prototype.line = function (x1, y1, x2, y2, color, width, cap) {
    var g = this.g;
    g.strokeStyle = color; g.lineWidth = width; g.lineCap = cap || 'butt';
    g.beginPath(); g.moveTo(x1, y1); g.lineTo(x2, y2); g.stroke();
  };

  Dash.prototype.rrect = function (x1, y1, x2, y2, r) {
    var g = this.g;
    g.beginPath();
    if (g.roundRect) { g.roundRect(x1, y1, x2 - x1, y2 - y1, r); return; }
    g.moveTo(x1 + r, y1); g.arcTo(x2, y1, x2, y2, r); g.arcTo(x2, y2, x1, y2, r);
    g.arcTo(x1, y2, x1, y1, r); g.arcTo(x1, y1, x2, y1, r); g.closePath();
  };

  Dash.prototype.stat = function (pal, x, y, label, value, unit) {
    this.text(label, x, y + 18, 15, pal.dim, LABELS);
    var w = this.text(value, x, y + 54, 32, pal.ink, DIGITS);
    if (unit) this.text(unit, x + w + 6, y + 54, 15, pal.dim, LABELS);
  };

  Dash.prototype.trip = function () { return (gps.distM / 1000).toFixed(1); };
  Dash.prototype.maxS = function () { return String(round(gps.maxKmh)); };
  Dash.prototype.avg = function () { return String(round(avgKmh())); };
  Dash.prototype.rideTime = function () {
    var s = Math.floor(gps.movingSec), h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60);
    return h > 0 ? h + ':' + pad2(m) : m + ':' + pad2(s % 60);
  };
  Dash.prototype.headingText = function () {
    if (gps.heading == null) return '--';
    var n = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'][Math.floor((gps.heading + 22.5) / 45) % 8];
    return round(gps.heading) + '° ' + n;
  };
  Dash.prototype.alt = function () { return gps.altitude == null ? '--' : String(round(gps.altitude)); };

  Dash.prototype.frame = function (nowMs) {
    var c = this.c, g = this.g;
    var dpr = Math.min(window.devicePixelRatio || 1, 3);
    var cssW = c.clientWidth, cssH = c.clientHeight;
    if (c.width !== Math.round(cssW * dpr) || c.height !== Math.round(cssH * dpr)) {
      c.width = Math.round(cssW * dpr); c.height = Math.round(cssH * dpr);
    }
    var s = Math.min(c.width / W, c.height / H);
    if (s <= 0) return;
    this.s = s;
    g.setTransform(1, 0, 0, 1, 0, 0);
    g.fillStyle = '#000'; g.fillRect(0, 0, c.width, c.height);
    g.translate((c.width - W * s) / 2, (c.height - H * s) / 2);
    g.scale(s, s);
    var pal = palette(this.style, this.night);
    g.fillStyle = pal.bg; g.fillRect(0, 0, W, H);

    var v = gps.speedKmh;
    this.shown += (v - this.shown) * 0.35;
    if (Math.abs(v - this.shown) < 0.05) this.shown = v;
    if (gps.heading != null) {
      var d = gps.heading - this.compass;
      while (d > 180) d -= 360;
      while (d < -180) d += 360;
      this.compass = (this.compass + d * 0.3 + 360) % 360;
    }

    this.drawStatus(pal);
    if (this.style === 'analog') this.drawAnalog(pal);
    else if (this.style === 'minimal') this.drawMinimal(pal);
    else if (this.style === 'cockpit') this.drawCockpit(pal);
    else this.drawVfd(pal);
    if (this.strip) this.drawSafeStrip();
  };

  Dash.prototype.drawStatus = function (pal) {
    var now = new Date();
    this.text(pad2(now.getHours()) + ':' + pad2(now.getMinutes()), 20, 34, 24, pal.ink, DIGITS);
    var g = this.g;
    g.fillStyle = '#F5B72E';
    g.beginPath(); g.arc(122, 26, 6, 0, Math.PI * 2); g.fill();
    this.text('DEMO', 134, 32, 17, pal.dim, LABELS);
    if (this.battery >= 0) this.text(this.battery + '%', 780, 32, 17, pal.dim, LABELS, 'right');
  };

  Dash.prototype.drawAnalog = function (pal) {
    var g = this.g, cx = 180, cy = 178, r = 136, top = 200, step = 10;
    g.strokeStyle = pal.line; g.lineWidth = 2;
    g.beginPath(); g.arc(cx, cy, r + 6, 0, Math.PI * 2); g.stroke();
    for (var v = 0; v <= top + 0.1; v += step) {
      var a = (150 + 240 * v / top) * Math.PI / 180;
      var big = round(v / step) % 2 === 0;
      var r1 = big ? r - 16 : r - 9;
      this.line(cx + r * Math.cos(a), cy + r * Math.sin(a), cx + r1 * Math.cos(a), cy + r1 * Math.sin(a),
        v >= top * 0.75 ? RED : pal.ink, big ? 3 : 1.5);
      if (big && round(v / step) % 4 === 0) {
        this.text(String(round(v)), cx + (r - 36) * Math.cos(a), cy + (r - 36) * Math.sin(a) + 6, 15, pal.ink, DIGITS, 'center');
      }
    }
    var na = (150 + 240 * Math.min(this.shown, top) / top) * Math.PI / 180;
    this.line(cx, cy, cx + (r - 8) * Math.cos(na), cy + (r - 8) * Math.sin(na), pal.acc, 6, 'round');
    g.fillStyle = pal.acc;
    g.beginPath(); g.arc(cx, cy, 11, 0, Math.PI * 2); g.fill();
    this.text(String(round(this.shown)), cx, cy + 74, 60, pal.ink, DIGITS, 'center');
    this.text('km/h', cx, cy + 98, 16, pal.dim, LABELS, 'center');

    var x1 = 380, x2 = 580;
    this.stat(pal, x1, 56, L.trip, this.trip(), 'km');
    this.stat(pal, x2, 56, L.max, this.maxS(), 'km/h');
    this.stat(pal, x1, 134, L.avg, this.avg(), 'km/h');
    this.stat(pal, x2, 134, L.time, this.rideTime(), '');
    this.stat(pal, x1, 212, L.heading, this.headingText(), '');
    this.stat(pal, x2, 212, L.alt, this.alt(), 'm');
    [56, 134, 212].forEach(function (y) { this.line(x1, y, 780, y, pal.line, 1); }, this);
  };

  Dash.prototype.drawVfd = function (pal) {
    var g = this.g, n = 30, gap = 4, segW = (760 - gap * (n - 1)) / n;
    var on = round(Math.min(this.shown / 200, 1) * n);
    for (var i = 0; i < n; i++) {
      var x = 20 + i * (segW + gap);
      var col = i >= 22 ? RED : pal.acc;
      g.save();
      g.fillStyle = col;
      g.globalAlpha = i < on ? 1 : 34 / 255;
      if (i < on && this.night) { g.shadowColor = col; g.shadowBlur = (8 * 1.15 + 1) * this.s; }
      this.rrect(x, 56, x + segW, 104, 2); g.fill();
      g.restore();
    }
    var w = this.text(String(round(this.shown)), 20, 262, 150, pal.acc, DIGITS, 'left', this.night);
    this.text('km/h', 20 + w + 10, 262, 22, pal.acc, DIGITS);

    var cells = [
      [L.trip, this.trip() + ' km'], [L.max, this.maxS() + ' km/h'],
      [L.avg, this.avg() + ' km/h'], [L.time, this.rideTime()],
      [L.heading, this.headingText()], [L.alt, this.alt() + ' m']
    ];
    var cw = 168, ch = 50;
    cells.forEach(function (cell, i) {
      var x = 440 + (i % 2) * (cw + 8), y = 124 + Math.floor(i / 2) * (ch + 4);
      g.save();
      g.strokeStyle = pal.acc; g.globalAlpha = 90 / 255; g.lineWidth = 1.5;
      this.rrect(x, y, x + cw, y + ch, 7); g.stroke();
      g.restore();
      this.text(cell[0], x + 9, y + 17, 13, pal.dim, LABELS);
      this.text(cell[1], x + 9, y + 42, 21, pal.acc, DIGITS);
    }, this);
  };

  Dash.prototype.drawMinimal = function (pal) {
    this.text(String(round(this.shown)), 400, 238, 190, pal.ink, DIGITS, 'center');
    this.text('km/h', 400, 266, 18, pal.dim, LABELS, 'center');
    var row = [[L.trip, this.trip() + ' km'], [L.time, this.rideTime()], [L.heading, this.headingText()]];
    row.forEach(function (cell, i) {
      var x = 230 + i * 170;
      this.text(cell[0], x, 290, 13, pal.dim, LABELS, 'center');
      this.text(cell[1], x, 316, 22, pal.ink, DIGITS, 'center');
    }, this);
  };

  Dash.prototype.drawCockpit = function (pal) {
    var g = this.g, cx = 140, cy = 184, r = 108;
    g.strokeStyle = pal.line; g.lineWidth = 2;
    g.beginPath(); g.arc(cx, cy, r, 0, Math.PI * 2); g.stroke();
    g.save();
    g.translate(cx, cy); g.rotate(-this.compass * Math.PI / 180); g.translate(-cx, -cy);
    for (var i = 0; i < 36; i++) {
      var a = i * 10 * Math.PI / 180;
      var len = i % 9 === 0 ? 16 : 7;
      var sx = Math.sin(a), cy0 = -Math.cos(a);
      this.line(cx + (r - 3) * sx, cy + (r - 3) * cy0, cx + (r - 3 - len) * sx, cy + (r - 3 - len) * cy0,
        pal.ink, i % 9 === 0 ? 3 : 1.2);
    }
    var ring = r - 36;
    this.text('N', cx, cy - ring + 8, 20, RED, DIGITS, 'center');
    this.text('E', cx + ring, cy + 8, 20, pal.ink, DIGITS, 'center');
    this.text('S', cx, cy + ring + 8, 20, pal.ink, DIGITS, 'center');
    this.text('W', cx - ring, cy + 8, 20, pal.ink, DIGITS, 'center');
    g.restore();
    g.fillStyle = pal.acc;
    g.beginPath(); g.moveTo(cx, cy - r - 2); g.lineTo(cx - 9, cy - r - 18); g.lineTo(cx + 9, cy - r - 18); g.closePath(); g.fill();
    this.text(this.headingText(), cx, cy + 8, 20, pal.acc, DIGITS, 'center');

    this.text(String(round(this.shown)), 410, 214, 128, pal.ink, DIGITS, 'center');
    this.text('km/h', 410, 244, 17, pal.dim, LABELS, 'center');
    var frac = Math.min(this.shown / 200, 1);
    g.fillStyle = pal.line; this.rrect(290, 264, 530, 278, 7); g.fill();
    if (frac > 0) { g.fillStyle = pal.acc; this.rrect(290, 264, 290 + 240 * frac, 278, 7); g.fill(); }

    this.stat(pal, 590, 50, L.trip, this.trip(), 'km');
    this.stat(pal, 590, 120, L.max, this.maxS(), 'km/h');
    this.stat(pal, 590, 190, L.time, this.rideTime(), '');
  };

  Dash.prototype.drawSafeStrip = function () {
    var g = this.g;
    g.fillStyle = 'rgba(255,51,85,0.333)';
    g.fillRect(0, SAFE_BOTTOM, W, H - SAFE_BOTTOM);
    g.fillRect(SAFE_RIGHT_X, SAFE_RIGHT_BOTTOM, W - SAFE_RIGHT_X, SAFE_BOTTOM - SAFE_RIGHT_BOTTOM);
    g.save();
    g.strokeStyle = 'rgba(255,51,85,0.8)'; g.lineWidth = 2; g.setLineDash([10, 8]);
    g.beginPath(); g.moveTo(0, SAFE_BOTTOM); g.lineTo(SAFE_RIGHT_X, SAFE_BOTTOM);
    g.lineTo(SAFE_RIGHT_X, SAFE_RIGHT_BOTTOM); g.lineTo(W, SAFE_RIGHT_BOTTOM); g.stroke();
    g.restore();
    this.text(L.strip, W / 2, 378, 18, '#FFFFFF', LABELS, 'center');
  };

  // ── wiring ──────────────────────────────────────────────────────────────────────────────────
  window.MotoDashPreview = { Dash: Dash, stepDemo: stepDemo, gps: gps };

  function start() {
    var canvas = document.getElementById('dash');
    if (!canvas || !canvas.getContext) return;
    var dash = new Dash(canvas);
    var params = new URLSearchParams(location.search);
    if (params.get('style')) dash.style = params.get('style');
    if (params.get('day') !== null) dash.night = false;
    if (params.get('strip') === '0') dash.strip = false;

    document.querySelectorAll('[data-style]').forEach(function (b) {
      b.setAttribute('aria-pressed', String(b.dataset.style === dash.style));
      b.addEventListener('click', function () {
        dash.style = b.dataset.style;
        document.querySelectorAll('[data-style]').forEach(function (o) {
          o.setAttribute('aria-pressed', String(o === b));
        });
      });
    });
    var light = document.getElementById('dash-light');
    if (light) {
      light.setAttribute('aria-pressed', String(!dash.night));
      light.addEventListener('click', function () {
        dash.night = !dash.night;
        light.setAttribute('aria-pressed', String(!dash.night));
      });
    }

    // Warm the demo up so the trip numbers aren't all zero on first paint.
    var t0 = Date.now() - 95000;
    for (var t = t0; t < Date.now(); t += 250) stepDemo(t);
    gps.lastMs = 0;
    dash.shown = gps.speedKmh;
    // The demo's altitude is the integral of sin(t/9), i.e. C − 9·cos(t/9): pick C so the warmed-up
    // value starts at a plausible height instead of wherever the 95 s warm-up left it.
    gps.altitude = 24 - 9 * Math.cos(Date.now() / 9000);

    var still = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    var last = 0;
    function loop(ts) {
      if (ts - last >= FRAME_MS) {
        last = ts;
        if (!still) stepDemo(Date.now());
        dash.frame(Date.now());
      }
      requestAnimationFrame(loop);
    }
    var fontsReady = document.fonts && document.fonts.load
      ? Promise.all([document.fonts.load('32px "MD Archivo Black"'), document.fonts.load('15px "MD Archivo SemiBold"')])
      : Promise.resolve();
    fontsReady.catch(function () {}).then(function () { requestAnimationFrame(loop); });
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start);
  else start();
})();
