// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash web preview: the ten "My dashboard" styles drawn in the browser.
// A line-by-line port of MyDashView.onDraw() in app/src/main/java/dev/zanderp/opencfmoto/MyDash.kt
// (same 800×416 panel space, sizes, colours and demo-ride formula), so the page shows what the app
// draws. If you change MyDash.kt, change this too. No OBD adapter here: every style shows its GPS-only layout.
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
      cockpit: night ? '#7CC4FF' : '#0B5FA8',
      led: night ? '#FF3B30' : '#D0201A',
      pit: night ? '#FFD60A' : '#8F6F00',
      classic: night ? '#F2C46D' : '#7A1F12',
      focus: night ? '#9BE15D' : '#2F6B00',
      sport: night ? '#FF2E63' : '#C4002F',
      touring: night ? '#A7B4FF' : '#3A47B5'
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
    else if (this.style === 'led') this.drawLed(pal);
    else if (this.style === 'pit') this.drawPit(pal);
    else if (this.style === 'classic') this.drawClassic(pal);
    else if (this.style === 'focus') this.drawFocus(pal);
    else if (this.style === 'sport') this.drawSport(pal);
    else if (this.style === 'touring') this.drawTouring(pal);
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

  // ── PLAN 8.3: LED, Pit, Classic, Focus, Sport, Touring (GPS-only layouts) ──────────────────────

  var TOP = 200;
  // Lit segments (bit 0 = a … bit 6 = g) of 0–9 on a seven-segment display.
  var SEG7 = [0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F];

  function hexA(hex, a) {
    var n = parseInt(hex.slice(1), 16);
    return 'rgba(' + (n >> 16 & 255) + ',' + (n >> 8 & 255) + ',' + (n & 255) + ',' + a + ')';
  }

  Dash.prototype.glow = function (color, r) {
    this.g.shadowColor = color; this.g.shadowBlur = (r * 1.15 + 1) * this.s;
  };

  Dash.prototype.speedFrac = function () { return Math.min(this.shown / TOP, 1); };

  Dash.prototype.cell = function (pal, x, y, label, value, unit, labelColor, size) {
    size = size || 26;
    this.text(label, x, y + 14, 13, labelColor || pal.dim, LABELS);
    var w = this.text(value, x, y + 16 + size, size, pal.ink, DIGITS);
    if (unit) this.text(unit, x + w + 5, y + 16 + size, 13, pal.dim, LABELS);
  };

  // Seven-segment readout, unlit segments faintly visible, leaning a little; y is the bottom of the digits.
  Dash.prototype.seg7 = function (str, x, y, h, on, off, glow) {
    var g = this.g, w = h * 0.5, t = h * 0.13, gap = h * 0.22, i = t * 0.9, hw = h / 2, self = this;
    g.save();
    g.translate(x, y);
    g.transform(1, 0, -0.08, 1, 0, 0);
    g.lineCap = 'round'; g.lineWidth = t;
    function seg(lit, x0, y0, x1, y1) {
      g.save();
      g.strokeStyle = lit ? on : off;
      if (lit && glow) self.glow(on, t);
      g.beginPath(); g.moveTo(x0, y0); g.lineTo(x1, y1); g.stroke();
      g.restore();
    }
    function dot(dx, dy) {
      g.save();
      g.fillStyle = on;
      if (glow) self.glow(on, t);
      g.beginPath(); g.arc(dx, dy, t * 0.62, 0, Math.PI * 2); g.fill();
      g.restore();
    }
    var ox = 0;
    for (var k = 0; k < str.length; k++) {
      var ch = str.charAt(k);
      if (ch === '.') dot(ox - gap / 2, 0);
      else if (ch === ':') { dot(ox + t, -h * 0.28); dot(ox + t, -h * 0.72); ox += 2 * t + gap; }
      else {
        var m = ch >= '0' && ch <= '9' ? SEG7[ch.charCodeAt(0) - 48] : (ch === '-' ? 0x40 : 0);
        seg(m & 0x01, ox + i, -h, ox + w - i, -h);
        seg(m & 0x02, ox + w, -h + i, ox + w, -hw - i);
        seg(m & 0x04, ox + w, -hw + i, ox + w, -i);
        seg(m & 0x08, ox + i, 0, ox + w - i, 0);
        seg(m & 0x10, ox, -hw + i, ox, -i);
        seg(m & 0x20, ox, -h + i, ox, -hw - i);
        seg(m & 0x40, ox + i, -hw, ox + w - i, -hw);
        ox += w + gap;
      }
    }
    g.restore();
    return ox - gap;
  };

  function seg7Width(str, h) {
    var w = h * 0.5, t = h * 0.13, gap = h * 0.22, ox = 0;
    for (var k = 0; k < str.length; k++) {
      var ch = str.charAt(k);
      ox += ch === '.' ? 0 : ch === ':' ? 2 * t + gap : w + gap;
    }
    return ox - gap;
  }

  Dash.prototype.drawLed = function (pal) {
    var g = this.g, night = this.night, on = pal.acc;
    var off = hexA(pal.acc, (night ? 0x22 : 0x2A) / 255);
    var n = 24, lit = round(this.speedFrac() * n);
    for (var i = 0; i < n; i++) {
      var col = i < 14 ? '#2BD96B' : i < 19 ? '#FFB020' : '#FF3B30';
      g.save();
      g.fillStyle = col;
      g.globalAlpha = i < lit ? 1 : (night ? 38 : 60) / 255;
      if (i < lit && night) this.glow(col, 9);
      g.beginPath(); g.arc(44 + i * (712 / (n - 1)), 70, 10, 0, Math.PI * 2); g.fill();
      g.restore();
    }
    var v = String(Math.max(0, Math.min(999, round(this.shown))));
    while (v.length < 3) v = ' ' + v;
    this.seg7(v, 40, 290, 176, on, off, night);
    this.text('km/h', 40, 318, 18, pal.dim, LABELS);

    var rows = [[L.trip + '  km', this.trip()], [L.time, this.rideTime()], [L.max + '  km/h', this.maxS()]];
    rows.forEach(function (row, r) {
      var base = 148 + r * 64;
      this.text(row[0], 450, base, 15, pal.dim, LABELS);
      this.seg7(row[1], 766 - seg7Width(row[1], 40), base, 40, on, off, night);
      if (r < rows.length - 1) this.line(450, base + 18, 770, base + 18, pal.line, 1);
    }, this);
  };

  Dash.prototype.drawPit = function (pal) {
    var g = this.g, night = this.night, n = 15, f = this.speedFrac(), lit = round(f * n);
    var top = f >= 0.95, flash = Math.floor(Date.now() / 120) % 2 === 0;
    for (var i = 0; i < n; i++) {
      var col = i < 5 ? '#22D36B' : i < 10 ? '#FF3B30' : '#3D7BFF';
      var on = top ? flash : i < lit;
      g.save();
      g.fillStyle = col;
      g.globalAlpha = on ? 1 : (night ? 40 : 64) / 255;
      if (on && night) this.glow(col, 10);
      g.beginPath(); g.arc(400 + (i - (n - 1) / 2) * 46, 68, 14, 0, Math.PI * 2); g.fill();
      g.restore();
    }
    g.strokeStyle = pal.acc; g.lineWidth = 3;
    this.rrect(250, 100, 550, 300, 12); g.stroke();
    this.text(String(round(this.shown)), 400, 248, 132, pal.ink, DIGITS, 'center');
    this.text('km/h', 400, 284, 17, pal.dim, LABELS, 'center');

    var left = [[L.max, this.maxS(), 'km/h'], [L.avg, this.avg(), 'km/h']];
    var right = [[L.trip, this.trip(), 'km'], [L.time, this.rideTime(), '']];
    [[36, left], [572, right]].forEach(function (side) {
      var col = side[0];
      side[1].forEach(function (it, r) {
        var y = 106 + r * 96;
        this.text(it[0], col, y + 16, 15, pal.acc, LABELS);
        this.line(col, y + 24, col + 26, y + 24, pal.acc, 2);
        var w = this.text(it[1], col, y + 68, 40, pal.ink, DIGITS);
        if (it[2]) this.text(it[2], col + w + 6, y + 68, 14, pal.dim, LABELS);
      }, this);
    }, this);
  };

  Dash.prototype.bezel = function (cx, cy, r, face, night) {
    var g = this.g;
    g.fillStyle = face;
    g.beginPath(); g.arc(cx, cy, r, 0, Math.PI * 2); g.fill();
    g.lineWidth = 7; g.strokeStyle = night ? '#4A4339' : '#9C958A';
    g.beginPath(); g.arc(cx, cy, r + 3.5, 0, Math.PI * 2); g.stroke();
    g.lineWidth = 2; g.strokeStyle = night ? '#8C826F' : '#D9D2C4';
    g.beginPath(); g.arc(cx, cy, r + 8, 0, Math.PI * 2); g.stroke();
  };

  // Ticks and numbers over 240° starting at the lower left.
  Dash.prototype.dialScale = function (cx, cy, r, max, minor, major, ink) {
    var steps = round(max / minor);
    for (var s = 0; s <= steps; s++) {
      var v = s * minor;
      var isMajor = Math.abs(v / major - round(v / major)) < 1e-3;
      var a = (150 + 240 * v / max) * Math.PI / 180, ca = Math.cos(a), sa = Math.sin(a);
      var r1 = r - 6, r0 = isMajor ? r - 22 : r - 14;
      this.line(cx + r1 * ca, cy + r1 * sa, cx + r0 * ca, cy + r0 * sa, ink, isMajor ? 3.5 : 1.6);
      if (isMajor) this.text(String(round(v)), cx + (r - 40) * ca, cy + (r - 40) * sa + 6, 17, ink, LABELS, 'center');
    }
  };

  Dash.prototype.dialNeedle = function (cx, cy, len, frac, color, night) {
    var g = this.g, a = (150 + 240 * frac) * Math.PI / 180, ca = Math.cos(a), sa = Math.sin(a);
    var bx = cx - 24 * ca, by = cy - 24 * sa;
    g.save();
    g.fillStyle = color;
    if (night) this.glow(color, 6);
    g.beginPath();
    g.moveTo(cx + len * ca, cy + len * sa);
    g.lineTo(bx - 5 * sa, by + 5 * ca);
    g.lineTo(bx + 5 * sa, by - 5 * ca);
    g.closePath(); g.fill();
    g.restore();
    g.fillStyle = '#26221D';
    g.beginPath(); g.arc(cx, cy, 13, 0, Math.PI * 2); g.fill();
    g.lineWidth = 2; g.strokeStyle = '#8C826F'; g.stroke();
  };

  Dash.prototype.clockFace = function (cx, cy, r, ink, hand) {
    var g = this.g;
    for (var m = 0; m < 60; m++) {
      var a = (m * 6 - 90) * Math.PI / 180, big = m % 5 === 0;
      var r1 = r - 6, r0 = big ? r - 20 : r - 12;
      this.line(cx + r1 * Math.cos(a), cy + r1 * Math.sin(a), cx + r0 * Math.cos(a), cy + r0 * Math.sin(a), ink, big ? 3.5 : 1.4);
    }
    [['12', -90], ['3', 0], ['6', 90], ['9', 180]].forEach(function (nd) {
      var a = nd[1] * Math.PI / 180;
      this.text(nd[0], cx + (r - 40) * Math.cos(a), cy + (r - 40) * Math.sin(a) + 8, 22, ink, LABELS, 'center');
    }, this);
    var now = new Date();
    var sec = now.getSeconds() + now.getMilliseconds() / 1000;
    var mins = now.getMinutes() + sec / 60;
    var hr = now.getHours() % 12 + mins / 60;
    var self = this;
    function handAt(deg, len, width, color) {
      var a = (deg - 90) * Math.PI / 180;
      self.line(cx - 14 * Math.cos(a), cy - 14 * Math.sin(a), cx + len * Math.cos(a), cy + len * Math.sin(a), color, width, 'round');
    }
    handAt(hr * 30, r * 0.5, 7, ink);
    handAt(mins * 6, r * 0.78, 4.5, ink);
    handAt(sec * 6, r * 0.84, 2, hand);
    g.fillStyle = hand;
    g.beginPath(); g.arc(cx, cy, 6, 0, Math.PI * 2); g.fill();
  };

  Dash.prototype.drawClassic = function (pal) {
    var g = this.g, night = this.night;
    var face = night ? '#15120E' : '#F4ECDA';
    var ink = night ? '#F2DDB0' : '#1A1611';
    var needle = '#E0482B';
    var sx = 196, sy = 184, r = 132;
    this.bezel(sx, sy, r, face, night);
    this.dialScale(sx, sy, r, TOP, 5, 20, ink);
    this.text('km/h', sx, sy - 42, 15, ink, LABELS, 'center');
    var drum = Math.min(Math.max(gps.distM / 1000, 0), 99999.9).toFixed(1);
    while (drum.length < 6) drum = '0' + drum;
    g.fillStyle = '#0B0B0B';
    this.rrect(sx - 54, sy + 40, sx + 54, sy + 70, 4); g.fill();
    this.text(drum, sx, sy + 63, 20, '#F1EDE4', DIGITS, 'center');
    this.dialNeedle(sx, sy, r - 14, this.speedFrac(), needle, night);

    var tx = 520;
    this.bezel(tx, sy, r, face, night);
    this.clockFace(tx, sy, r, ink, needle);

    var items = [[L.time, this.rideTime()], [L.max + ' km/h', this.maxS()], [L.alt + ' m', this.alt()]];
    items.forEach(function (it, i) { this.cell(pal, 684, 70 + i * 70, it[0], it[1], '', null, 24); }, this);
  };

  Dash.prototype.drawFocus = function (pal) {
    var g = this.g;
    this.text(String(round(this.shown)), 350, 304, 300, pal.ink, DIGITS, 'center');
    this.text('km/h', 712, 90, 20, pal.dim, LABELS, 'center');
    var f = this.speedFrac();
    g.fillStyle = pal.line; this.rrect(704, 108, 720, 270, 8); g.fill();
    if (f > 0) { g.fillStyle = pal.acc; this.rrect(704, 270 - 162 * f, 720, 270, 8); g.fill(); }
  };

  Dash.prototype.drawSport = function (pal) {
    var g = this.g, n = 36, lit = round(this.speedFrac() * n), x0 = 30, segW = 740 / n;
    function topAt(t) { return 166 - 92 * Math.pow(t, 0.8); }
    function thick(t) { return 22 + 18 * t; }
    for (var i = 0; i < n; i++) {
      var t0 = i / n, t1 = (i + 1) / n;
      var xa = x0 + i * segW + 1.5, xb = x0 + (i + 1) * segW - 1.5;
      g.fillStyle = i < lit ? (i >= n * 0.8 ? RED : pal.acc) : pal.line;
      g.beginPath();
      g.moveTo(xa, topAt(t0)); g.lineTo(xb, topAt(t1)); g.lineTo(xb, topAt(t1) + thick(t1)); g.lineTo(xa, topAt(t0) + thick(t0));
      g.closePath(); g.fill();
    }
    var marks = 5;
    for (var m = 0; m <= marks; m++) {
      var t = m / marks;
      this.text(String(round(TOP * t)), x0 + 740 * t, topAt(t) - 10, 15, pal.dim, LABELS, 'center');
    }
    this.text('km/h', 36, 214, 14, pal.dim, LABELS);

    g.save();
    g.translate(452, 300);
    g.transform(1, 0, -0.12, 1, 0, 0);
    this.text(String(round(this.shown)), 0, 0, 150, pal.ink, DIGITS, 'right');
    g.restore();
    this.text('km/h', 462, 300, 18, pal.acc, DIGITS);

    var cells = [[L.max, this.maxS(), 'km/h'], [L.avg, this.avg(), 'km/h'], [L.trip, this.trip(), 'km'], [L.time, this.rideTime(), '']];
    cells.forEach(function (it, i) {
      this.cell(pal, 548 + (i % 2) * 120, 176 + Math.floor(i / 2) * 56, it[0], it[1], it[2], pal.acc, 24);
    }, this);
  };

  Dash.prototype.drawTouring = function (pal) {
    var g = this.g, x0 = 40, x1 = 760, y0 = 50, y1 = 106, mid = 400, ppd = 6;
    g.fillStyle = pal.line; this.rrect(x0, y0, x1, y1, 10); g.fill();
    var h = gps.heading == null ? null : this.compass;
    if (h != null) {
      g.save();
      g.beginPath(); g.rect(x0, y0, x1 - x0, y1 - y0); g.clip();
      for (var d = Math.floor((h - 64) / 5) * 5; d <= h + 64; d += 5) {
        var x = mid + (d - h) * ppd;
        var dn = ((round(d) % 360) + 360) % 360;
        if (dn % 45 === 0) {
          this.line(x, y0, x, y0 + 14, pal.ink, 3);
          var name = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'][dn / 45];
          this.text(name, x, y1 - 10, 20, dn === 0 ? RED : pal.ink, DIGITS, 'center');
        } else if (dn % 15 === 0) {
          this.line(x, y0, x, y0 + 10, pal.ink, 2);
          this.text(String(dn), x, y1 - 12, 13, pal.dim, LABELS, 'center');
        } else {
          this.line(x, y0, x, y0 + 7, pal.ink, 1.2);
        }
      }
      g.restore();
    } else {
      this.text('--', mid, y1 - 16, 20, pal.dim, DIGITS, 'center');
    }
    g.fillStyle = pal.acc;
    g.beginPath(); g.moveTo(mid, y1 - 2); g.lineTo(mid - 8, y1 + 10); g.lineTo(mid + 8, y1 + 10); g.closePath(); g.fill();
    if (h != null) this.text(round(h) + '°', mid, y1 + 34, 20, pal.acc, DIGITS, 'center');

    var w = this.text(String(round(this.shown)), 40, 280, 124, pal.ink, DIGITS);
    this.text('km/h', 40 + w + 10, 280, 18, pal.dim, LABELS);

    var cells = [[L.trip, this.trip(), 'km'], [L.time, this.rideTime(), ''], [L.avg, this.avg(), 'km/h'],
      [L.max, this.maxS(), 'km/h'], [L.alt, this.alt(), 'm']];
    this.line(604, 156, 604, 284, pal.line, 1);
    this.line(450, 198, 770, 198, pal.line, 1);
    this.line(450, 242, 770, 242, pal.line, 1);
    cells.forEach(function (it, i) {
      this.cell(pal, 456 + (i % 2) * 160, 154 + Math.floor(i / 2) * 44, it[0], it[1], it[2], null, 22);
    }, this);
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
