// MilkDrop visuals for Cadence, rendered by Butterchurn (MIT) with the community preset packs.
// Audio comes from the app (the PCM it is playing), not from a microphone.
// Next to them: the Fosfora visuals (fosfora.js), and the person's own GIFs, pictures and videos.
(function () {
  'use strict';
  var bridge = window.CadenceMilk;
  var canvas = document.getElementById('c');
  var viz = null;
  var presets = {};
  var quality = 0.75;
  var mono = new Uint8Array(1024);
  var useLevels = true;

  var FOS = 'Fosfora \u00b7 ';
  var OWN = 'Mine \u00b7 ';
  var layers = { milk: canvas, fos: document.getElementById('f'), own: document.getElementById('own') };
  var showing = 'milk';
  var fos = null;
  var fosBroken = false;
  var fosScale = 1;
  var ears = null;
  var mine = {};
  var lastTime = 0;
  var slow = 0;
  var pace = 0;

  var small = false;
  var counted = 0;
  var countedFrom = 0;
  var begun = false;

  // On a phone that can only draw a few pictures a second, the visuals would hold up everything else:
  // draw them coarser, and between the decks stop them when even that doesn't help.
  function tooSlow(ms) {
    if (!begun) return false;
    if (!countedFrom) { countedFrom = ms + 2000; counted = 0; }
    if (ms < countedFrom) return false;
    counted++;
    if (ms - countedFrom > 2500) {
      var rate = counted * 1000 / (ms - countedFrom);
      countedFrom = 0; counted = 0;
      if (rate < 12 && !document.hidden) {
        console.log('too slow: ' + rate.toFixed(1) + ' a second at quality ' + quality.toFixed(2));
        if (quality > 0.2) { quality *= 0.6; resize(); return false; }
        if (!small) return false;
        stopped = true;
        if (bridge) bridge.onError('too slow');
        return true;
      }
    }
    return false;
  }
  var stopped = false;

  function show(kind) {
    showing = kind;
    for (var k in layers) layers[k].classList.toggle('on', k === kind);
    if (kind !== 'own') setTimeout(function () { if (showing !== 'own') layers.own.textContent = ''; }, 900);
  }

  function sizeFos() {
    var s = size();
    // These are heavier than the MilkDrop ones: at most about 0.5 megapixel, less on a phone that can't keep up.
    var k = Math.min(1, Math.sqrt(520000 / (s.w * s.h))) * fosScale;
    layers.fos.width = Math.max(48, Math.round(s.w * k));
    layers.fos.height = Math.max(48, Math.round(s.h * k));
  }

  function loadFos(name) {
    if (fosBroken) return false;
    try {
      if (!fos) { fos = new window.CadenceFosfora(layers.fos); layers.fos.addEventListener('webglcontextlost', function () { fos = null; fosBroken = true; }); }
      sizeFos();
      if (!fos.load(name.slice(FOS.length))) return false;
      slow = 0; pace = 0;
      show('fos');
      return true;
    } catch (e) {
      console.log('Fosfora: ' + e);
      return false;
    }
  }

  function loadOwn(name) {
    var it = mine[name];
    if (!it) return false;
    var el = document.createElement(it.video ? 'video' : 'img');
    if (it.video) { el.muted = true; el.loop = true; el.autoplay = true; el.playsInline = true; }
    // Fill the screen unless that would cut most of it away.
    el.onload = el.onloadedmetadata = function () {
      var a = (el.naturalWidth || el.videoWidth) / (el.naturalHeight || el.videoHeight), b = window.innerWidth / window.innerHeight;
      if (Math.max(a / b, b / a) > 1.9) el.className = 'whole';
    };
    el.src = it.url;
    layers.own.textContent = '';
    layers.own.appendChild(el);
    show('own');
    return true;
  }

  function readMine() {
    mine = {};
    try { JSON.parse(bridge && bridge.mine ? bridge.mine() : '[]').forEach(function (m) { mine[OWN + m.name] = m; }); } catch (e) { mine = {}; }
  }

  function tellNames() {
    var by = function (a, b) { return a.toLowerCase().localeCompare(b.toLowerCase()); };
    var f = fosBroken || !window.CadenceFosfora ? [] : window.CadenceFosfora.names().map(function (n) { return FOS + n; });
    var names = Object.keys(mine).sort(by).concat(f.sort(by), Object.keys(presets).sort(by));
    if (bridge) bridge.onReady(JSON.stringify(names));
  }

  function loadScript(name) {
    return new Promise(function (resolve) {
      var s = document.createElement('script');
      s.src = 'lib/' + name;
      s.onload = resolve;
      s.onerror = resolve;
      document.body.appendChild(s);
    });
  }

  function size() {
    var dpr = (window.devicePixelRatio || 1) * quality;
    return { w: Math.max(64, Math.round(window.innerWidth * dpr)), h: Math.max(64, Math.round(window.innerHeight * dpr)) };
  }

  function resize() {
    if (fos) sizeFos();
    if (!viz) return;
    var s = size();
    canvas.width = s.w;
    canvas.height = s.h;
    viz.setRendererSize(s.w, s.h);
  }

  function readAudio() {
    var data = bridge ? bridge.frame() : '';
    if (data) {
      var bin = atob(data);
      var n = Math.min(1024, bin.length);
      for (var i = 0; i < n; i++) mono[i] = bin.charCodeAt(i);
    } else {
      mono.fill(128);
    }
  }

  function loop(ms) {
    if (stopped) return;
    requestAnimationFrame(loop);
    // Between the decks half the pictures are enough: smooth sound and controls come first.
    if (small && ms - lastTime * 1000 < 30) return;
    if (tooSlow(ms)) return;
    var now = (ms || 0) / 1000, dt = Math.min(0.1, Math.max(0.001, now - lastTime));
    lastTime = now;
    readAudio();
    if (showing === 'milk') {
      if (!viz) return;
      try {
        if (useLevels) viz.render({ audioLevels: { timeByteArray: mono, timeByteArrayL: mono, timeByteArrayR: mono } });
        else viz.render();
      } catch (e) {
        useLevels = false;
      }
      return;
    }
    if (!ears) ears = new window.CadenceEars();
    var f = ears.listen(mono, now, dt);
    if (showing === 'own') {
      var el = layers.own.firstChild;
      if (el) {
        el.style.transform = 'scale(' + (1.02 + 0.07 * (f.kick || 0)).toFixed(3) + ')';
        layers.own.style.filter = 'brightness(' + (0.82 + 0.25 * (f.rms || 0) + 0.15 * (f.kick || 0)).toFixed(2) + ')';
      }
      return;
    }
    if (!fos) return;
    fos.render(mono, f, ears, dt);
    // Too slow for this phone: draw it smaller, step by step.
    pace++;
    if (dt > 0.03) slow++;
    if (pace >= 60) {
      if (slow > 30 && fosScale > 0.35) { fosScale *= 0.75; sizeFos(); }
      pace = 0; slow = 0;
    }
  }

  function addPack(global) {
    var m = window[global];
    if (!m) return;
    var mod = m.default || m;
    var p = typeof mod.getPresets === 'function' ? mod.getPresets() : mod;
    for (var k in p) if (Object.prototype.hasOwnProperty.call(p, k)) presets[k] = p[k];
  }

  async function init() {
    if (bridge) quality = parseFloat(bridge.quality()) || 0.75;
    window.addEventListener('resize', resize);
    small = !!(bridge && bridge.small && bridge.small());
    readMine();
    requestAnimationFrame(loop);
    var files = (window.MILK_FILES || ['butterchurn.min.js', 'butterchurnPresets.min.js']).slice();
    files.sort(function (a, b) { return (a === 'butterchurn.min.js' ? -1 : 0) - (b === 'butterchurn.min.js' ? -1 : 0); });
    for (var i = 0; i < files.length; i++) await loadScript(files[i]);

    var bc = window.butterchurn && (window.butterchurn.default || window.butterchurn);
    if (!bc || !bc.createVisualizer) {
      tellNames();
      return;
    }
    ['butterchurnPresets', 'butterchurnPresetsExtra', 'butterchurnPresetsExtra2', 'butterchurnPresetsMD1', 'butterchurnPresetsNonMinimal']
      .forEach(addPack);

    var AC = window.AudioContext || window.webkitAudioContext;
    var ctx = new AC();
    var s = size();
    canvas.width = s.w;
    canvas.height = s.h;
    viz = bc.createVisualizer(ctx, canvas, { width: s.w, height: s.h, pixelRatio: 1, textureRatio: 1 });

    tellNames();
  }

  // Called from the app.
  window.cadence = {
    load: function (name, blend) {
      if (name.indexOf(FOS) === 0) {
        // One this phone can't draw: take a MilkDrop one instead.
        if (!loadFos(name)) { var all = Object.keys(presets); if (all.length) this.load(all[Math.floor(Math.random() * all.length)], 0); return; }
      } else if (name.indexOf(OWN) === 0) {
        if (!loadOwn(name)) return;
      } else {
        if (!viz || !presets[name]) return;
        viz.loadPreset(presets[name], showing === 'milk' ? blend : 0);
        show('milk');
      }
      begun = true;
      countedFrom = 0;    // the first moments of a new visual are always slow; they don't count
      if (bridge) bridge.onPreset(name);
    },
    // The person added or removed a file of their own.
    refresh: function () {
      readMine();
      tellNames();
    },
    setQuality: function (q) {
      quality = q;
      resize();
    }
  };

  init();
})();
