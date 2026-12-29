// Plays the Fosfora visuals (fosfora-data.js) on WebGL2 and works out what they want to know about the music.
(function () {
  'use strict';

  // ---- Listening ----------------------------------------------------------------------------
  // From 1024 samples a frame: seven bands, loudness, beats and tempo, each scaled to how loud this song is.
  var N = 1024;
  var EDGES = [20, 60, 250, 500, 2000, 4000, 6000, 16000];
  function Ears() {
    this.re = new Float32Array(N); this.im = new Float32Array(N);
    this.mag = new Float32Array(N / 2); this.old = new Float32Array(N / 2);
    this.win = new Float32Array(N); this.rev = new Uint16Array(N);
    var bits = Math.log2(N);
    for (var i = 0; i < N; i++) {
      this.win[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (N - 1));
      var r = 0; for (var b = 0; b < bits; b++) if (i & (1 << b)) r |= 1 << (bits - 1 - b);
      this.rev[i] = r;
    }
    this.top = {}; this.f = {}; this.gaps = [];
    this.lastBeat = 0; this.period = 0.5; this.beats = 0; this.fluxAvg = 0;
  }
  Ears.prototype.fft = function (pcm) {
    var re = this.re, im = this.im, i, j, k;
    for (i = 0; i < N; i++) { re[this.rev[i]] = ((pcm[i] - 128) / 128) * this.win[i]; im[i] = 0; }
    for (var len = 2; len <= N; len <<= 1) {
      var a = -2 * Math.PI / len, cr = Math.cos(a), ci = Math.sin(a), h = len >> 1;
      for (i = 0; i < N; i += len) {
        var wr = 1, wi = 0;
        for (j = i, k = i + h; j < i + h; j++, k++) {
          var xr = re[k] * wr - im[k] * wi, xi = re[k] * wi + im[k] * wr;
          re[k] = re[j] - xr; im[k] = im[j] - xi; re[j] += xr; im[j] += xi;
          var t = wr * cr - wi * ci; wi = wr * ci + wi * cr; wr = t;
        }
      }
    }
    for (i = 0; i < N / 2; i++) { this.old[i] = this.mag[i]; this.mag[i] = Math.sqrt(re[i] * re[i] + im[i] * im[i]) / (N / 4); }
  };
  // 0..1 against the loudest of the last while; silence stays silent.
  Ears.prototype.fit = function (name, v, floor, dt) {
    var t = Math.max(v, (this.top[name] || floor) * Math.exp(-dt / 12), floor);
    this.top[name] = t;
    return Math.min(1, v / t);
  };
  Ears.prototype.ease = function (name, v, up, down, dt) {
    var o = this.f[name] || 0;
    return (this.f[name] = o + (v - o) * (1 - Math.exp(-dt / (v > o ? up : down))));
  };
  Ears.prototype.listen = function (pcm, now, dt) {
    this.fft(pcm);
    var hz = 44100 / N, f = this.f, m = this.mag, i, sum = 0, cen = 0, flux = 0, low = 0, log = 0, zc = 0, sq = 0;
    var names = ['sub_bass', 'bass', 'low_mid', 'mid', 'upper_mid', 'presence', 'brilliance'];
    for (var b = 0; b < 7; b++) {
      var lo = Math.max(1, Math.round(EDGES[b] / hz)), hi = Math.max(lo + 1, Math.round(EDGES[b + 1] / hz)), e = 0;
      for (i = lo; i < hi; i++) e += m[i] * m[i];
      this.ease(names[b], this.fit(names[b], Math.sqrt(e / (hi - lo)), 0.004, dt), 0.02, 0.16, dt);
    }
    for (i = 1; i < N / 2; i++) {
      sum += m[i]; cen += m[i] * i; log += Math.log(m[i] + 1e-7);
      var d = m[i] - this.old[i]; if (d > 0) { flux += d; if (i < 6) low += d; }
    }
    for (i = 1; i < N; i++) { var s = (pcm[i] - 128) / 128; sq += s * s; if ((pcm[i] - 128) * (pcm[i - 1] - 128) < 0) zc++; }
    var rms = Math.sqrt(sq / N), quiet = rms < 0.004, c = sum > 1e-4 ? cen / sum : 0, spread = 0, acc = 0, roll = 0;
    for (i = 1; i < N / 2; i++) { spread += m[i] * (i - c) * (i - c); if (acc < 0.85 * sum) { acc += m[i]; roll = i; } }
    this.ease('rms', this.fit('rms', rms, 0.02, dt), 0.03, 0.25, dt);
    this.ease('centroid', quiet ? 0 : Math.min(1, c * hz / 6000), 0.1, 0.1, dt);
    this.ease('bandwidth', quiet ? 0 : Math.min(1, Math.sqrt(spread / Math.max(sum, 1e-4)) * hz / 6000), 0.1, 0.1, dt);
    this.ease('rolloff', Math.min(1, roll * hz / 12000), 0.1, 0.1, dt);
    this.ease('flatness', quiet ? 0 : Math.min(1, 2 * Math.exp(log / (N / 2)) / (sum / (N / 2) + 1e-7)), 0.15, 0.15, dt);
    this.ease('zcr', Math.min(1, zc / 300), 0.1, 0.1, dt);
    this.ease('flux', this.fit('flux', flux, 0.05, dt), 0.01, 0.1, dt);

    // A beat is a jump in the low end, well above the usual, not too soon after the last one.
    var hit = low > 0.02 && low > this.fluxAvg * 2.2 && now - this.lastBeat > 0.26;
    this.fluxAvg += (low - this.fluxAvg) * (1 - Math.exp(-dt / 0.6));
    f.beat = 0;
    if (hit) {
      var gap = now - this.lastBeat;
      if (gap < 1.1) {
        while (gap < 0.34) gap *= 2; while (gap > 0.69) gap /= 2;
        this.gaps.push(gap); if (this.gaps.length > 12) this.gaps.shift();
        this.period = this.gaps.slice().sort(function (a, b) { return a - b; })[this.gaps.length >> 1];
      }
      this.lastBeat = now; this.beats++; f.beat = 1; f.kick = 1; f.onset = 1; f.beat_strength = 1;
    } else {
      f.kick = (f.kick || 0) * Math.exp(-dt / 0.12);
      f.onset = (f.onset || 0) * Math.exp(-dt / 0.09);
      f.beat_strength = (f.beat_strength || 0) * Math.exp(-dt / 1.5);
    }
    f.beat_phase = Math.min(0.999, (now - this.lastBeat) / this.period % 1);
    f.bpm = 60 / this.period / 300;
    f.beat_index = this.beats; f.bar_index = this.beats >> 2; f.beat_in_bar = this.beats % 4;
    f.bar_phase = (f.beat_in_bar + f.beat_phase) / 4; f.downbeat = f.beat && f.beat_in_bar === 0 ? 1 : 0;
    f.tempo_confidence = this.gaps.length > 6 ? 0.8 : 0; f.beat_locked = this.gaps.length > 6 ? 1 : 0;
    f.loudness_m = f.loudness_s = f.rms; f.pan = 0.5; f.stereo_width = 0.3; f.stereo_corr = 0.8;
    f.percussive_energy = f.kick; f.harmonic_energy = f.mid; f.harmonic_ratio = 0.5; f.contrast_mean = 0.5;
    // Twelve notes, loudest = 1.
    var ch = this.chroma || (this.chroma = new Float32Array(12)), now12 = new Float32Array(12), mx = 1e-4, best = 0;
    for (i = 3; i < 100; i++) now12[((Math.round(12 * Math.log2(i * hz / 440)) + 9) % 12 + 12) % 12] += m[i];
    for (i = 0; i < 12; i++) mx = Math.max(mx, now12[i]);
    for (i = 0; i < 12; i++) { ch[i] += ((quiet ? 0 : now12[i] / mx) - ch[i]) * (1 - Math.exp(-dt / 0.2)); if (ch[i] > ch[best]) best = i; }
    f.dominant_chroma = best / 11;
    return f;
  };
  window.CadenceEars = Ears;

  // ---- Drawing ------------------------------------------------------------------------------
  var VS = '#version 300 es\nvoid main(){vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);gl_Position=vec4(p*2.-1.,0.,1.);}';
  var HEAD = '#version 300 es\nprecision highp float;out vec4 o;uniform sampler2D a,b;uniform vec2 size,dir;uniform vec4 k,k2;';
  var BRIGHT = HEAD + 'void main(){vec3 c=min(texture(a,gl_FragCoord.xy/size).rgb,vec3(8.));float l=dot(c,vec3(.2126,.7152,.0722));o=vec4(c*smoothstep(k.x-.1,k.x+.2,l),1.);}';
  var BLUR = HEAD + 'void main(){vec2 u=gl_FragCoord.xy/size;vec3 c=texture(a,u).rgb*.227;' +
    'c+=(texture(a,u+dir*1.385).rgb+texture(a,u-dir*1.385).rgb)*.316;c+=(texture(a,u+dir*3.231).rgb+texture(a,u-dir*3.231).rgb)*.0703;o=vec4(c,1.);}';
  // The effects count rows from the top, WebGL from the bottom: turned over here, once.
  var FINAL = HEAD + 'void main(){vec2 u=gl_FragCoord.xy/size;u.y=1.-u.y;vec2 q=(u-.5)*k.z;vec3 c=vec3(texture(a,u+q).r,texture(a,u).g,texture(a,u-q).b);' +
    'c+=texture(b,u).rgb*k.x;c*=k2.x;c=k.w>.5?clamp(c*(2.51*c+.03)/(c*(2.43*c+.59)+.14),0.,1.):clamp(c,0.,1.);' +
    'float d=length(u-.5)*1.414;c*=1.-k.y*d*d;o=vec4(c,1.);}';

  function Fosfora(canvas) {
    var gl = canvas.getContext('webgl2', { alpha: false, antialias: false, depth: false, powerPreference: 'high-performance' });
    if (!gl || !(gl.getExtension('EXT_color_buffer_float') || gl.getExtension('EXT_color_buffer_half_float'))) throw new Error('no half float');
    gl.getExtension('OES_texture_float_linear');
    this.gl = gl; this.canvas = canvas; this.progs = {}; this.vao = gl.createVertexArray();
    this.wave = this.data(N, 1, gl.RG16F, gl.RG); this.spec = this.data(512, 1, gl.R16F, gl.RED); this.none = this.data(1, 1, gl.R16F, gl.RED);
    this.ubo = gl.createBuffer(); this.effect = null; this.targets = {}; this.t = 0; this.n = 0;
  }
  Fosfora.names = function () { return window.FOSFORA ? window.FOSFORA.effects.map(function (e) { return e.name; }) : []; };
  Fosfora.prototype.data = function (w, h, inner, fmt) {
    var gl = this.gl, t = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, t);
    gl.texImage2D(gl.TEXTURE_2D, 0, inner, w, h, 0, fmt, gl.FLOAT, null);
    this.smooth(); return t;
  };
  Fosfora.prototype.smooth = function () {
    var gl = this.gl;
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
  };
  Fosfora.prototype.target = function (w, h) {
    var gl = this.gl, t = gl.createTexture(), f = gl.createFramebuffer();
    gl.bindTexture(gl.TEXTURE_2D, t);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, w, h, 0, gl.RGBA, gl.HALF_FLOAT, null);
    this.smooth();
    gl.bindFramebuffer(gl.FRAMEBUFFER, f);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0);
    gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT);
    return { tex: t, fb: f, w: w, h: h };
  };
  Fosfora.prototype.program = function (key, source) {
    if (this.progs[key]) return this.progs[key];
    var gl = this.gl, p = gl.createProgram();
    [[gl.VERTEX_SHADER, VS], [gl.FRAGMENT_SHADER, source]].forEach(function (s) {
      var x = gl.createShader(s[0]); gl.shaderSource(x, s[1]); gl.compileShader(x); gl.attachShader(p, x);
      if (!gl.getShaderParameter(x, gl.COMPILE_STATUS) && !gl.isContextLost()) throw new Error(key + ': ' + gl.getShaderInfoLog(x));
    });
    gl.linkProgram(p);
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(key + ': ' + gl.getProgramInfoLog(p));
    var r = { p: p, tex: [], at: {}, size: 0, u: {} }, i, names = [], ids = [];
    gl.useProgram(p);
    for (i = 0; i < gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i++) {
      var a = gl.getActiveUniform(p, i), m = /_group_0_binding_(\d+)_fs$/.exec(a.name);
      if (a.type === gl.SAMPLER_2D && m) { gl.uniform1i(gl.getUniformLocation(p, a.name), r.tex.length); r.tex.push(+m[1]); }
      else if (gl.getUniformLocation(p, a.name)) r.u[a.name] = gl.getUniformLocation(p, a.name);
      else { names.push(a.name.replace(/^.*\./, '').replace(/\[0\]$/, '').replace(/_$/, '')); ids.push(i); }
    }
    if (ids.length) {
      var off = gl.getActiveUniforms(p, ids, gl.UNIFORM_OFFSET);
      names.forEach(function (n, j) { r.at[n] = off[j] / 4; });
      r.size = gl.getActiveUniformBlockParameter(p, 0, gl.UNIFORM_BLOCK_DATA_SIZE) / 4;
      gl.uniformBlockBinding(p, 0, 0);
    }
    return (this.progs[key] = r);
  };
  Fosfora.prototype.load = function (name) {
    var self = this, D = window.FOSFORA, e = D.effects.filter(function (x) { return x.name === name; })[0];
    if (!e) return false;
    e.passes.forEach(function (p) { self.program(p.shader, D.shaders[p.shader]); });
    this.effect = e; this.sum = e.rates.map(function () { return 0; }); this.n = 0; this.t = Math.random() * 60;
    this.resize(true);
    return true;
  };
  Fosfora.prototype.resize = function (force) {
    var w = this.canvas.width, h = this.canvas.height, gl = this.gl, self = this, k;
    if (!this.effect || (!force && this.w === w && this.h === h)) return;
    for (k in this.targets) this.targets[k].forEach(function (t) { gl.deleteTexture(t.tex); gl.deleteFramebuffer(t.fb); });
    this.w = w; this.h = h; this.targets = {}; this.n = 0;
    var add = function (id, s) { var a = Math.max(1, Math.round(w * s)), b = Math.max(1, Math.round(h * s)); self.targets[id] = [self.target(a, b), self.target(a, b)]; };
    this.effect.passes.forEach(function (p) { add(p.name, p.scale); });
    add('*glow', 0.25);
  };
  Fosfora.prototype.draw = function (prog, target, textures) {
    var gl = this.gl;
    gl.useProgram(prog.p);
    textures.forEach(function (t, i) { gl.activeTexture(gl.TEXTURE0 + i); gl.bindTexture(gl.TEXTURE_2D, t); });
    gl.bindFramebuffer(gl.FRAMEBUFFER, target ? target.fb : null);
    gl.viewport(0, 0, target ? target.w : this.w, target ? target.h : this.h);
  };
  Fosfora.prototype.render = function (pcm, f, ears, dt) {
    var e = this.effect, gl = this.gl, self = this, i;
    if (!e || gl.isContextLost()) return;
    this.resize(false);
    dt = Math.min(dt, 0.05); this.t += dt; this.n++;
    for (i = 0; i < e.rates.length; i++) { var v = e.params[e.rates[i][0]]; this.sum[i] += e.rates[i][1] ? (v > 0 ? dt / v : 0) : v * dt; }
    var w2 = this.w2 || (this.w2 = new Float32Array(N * 2)), sp = this.sp || (this.sp = new Float32Array(512));
    for (i = 0; i < N; i++) w2[2 * i] = w2[2 * i + 1] = (pcm[i] - 128) / 128;
    for (i = 0; i < 512; i++) sp[i] = Math.max(0, Math.min(1, 1 + Math.log10(ears.mag[i] + 1e-6) / 3.5));
    gl.bindVertexArray(this.vao); gl.disable(gl.BLEND);
    gl.activeTexture(gl.TEXTURE0);
    gl.bindTexture(gl.TEXTURE_2D, this.wave); gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, N, 1, gl.RG, gl.FLOAT, w2);
    gl.bindTexture(gl.TEXTURE_2D, this.spec); gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, 512, 1, gl.RED, gl.FLOAT, sp);

    // [0] is the newest picture of every pass, [1] the one before.
    var drawn = {};
    e.passes.forEach(function (p) {
      var prog = self.program(p.shader), all = p.in.concat(p.prev);
      for (var turn = 0; turn < p.times; turn++) {
        var pair = self.targets[p.name], out = pair[1], buf = new Float32Array(prog.size), at = prog.at, k;
        for (k in f) if (at[k] !== undefined) buf[at[k]] = f[k];
        if (at.time !== undefined) buf[at.time] = self.t;
        if (at.delta_time !== undefined) buf[at.delta_time] = dt / p.times;
        if (at.frame_index !== undefined) buf[at.frame_index] = self.n - 1;
        if (at.feedback_decay !== undefined) buf[at.feedback_decay] = 0.88;
        if (at.resolution !== undefined) { buf[at.resolution] = out.w; buf[at.resolution + 1] = out.h; }
        if (at.params !== undefined) { buf.set(e.params, at.params); buf.set(self.sum, at.params + e.params.length); }
        if (at.chroma !== undefined && ears.chroma) buf.set(ears.chroma, at.chroma);
        if (at.band_pan !== undefined) buf.fill(0.5, at.band_pan, at.band_pan + 8);
        self.draw(prog, out, prog.tex.map(function (b) {
          if (b === 1) return pair[0].tex;
          if (b === 3) return self.wave; if (b === 4) return self.spec; if (b === 5) return self.none;
          // Earlier passes give this frame's picture; a pass that hasn't run yet still holds the last frame's.
          return self.targets[all[(b - 7) >> 1]][0].tex;
        }));
        if (prog.size) { gl.bindBuffer(gl.UNIFORM_BUFFER, self.ubo); gl.bufferData(gl.UNIFORM_BUFFER, buf, gl.DYNAMIC_DRAW); gl.bindBufferBase(gl.UNIFORM_BUFFER, 0, self.ubo); }
        gl.drawArrays(gl.TRIANGLES, 0, 3);
        self.targets[p.name] = [out, pair[0]];
      }
    });

    var last = this.targets[e.passes[e.passes.length - 1].name][0], P = e.post, g = this.targets['*glow'];
    var glow = P.enabled && P.bloom_enabled !== false ? (P.bloom_intensity || 0) : 0;
    var pass = function (id, src, out, tex, k, dir) {
      var pr = self.program(id, src); self.draw(pr, out, tex); var w = out ? out.w : self.w, h = out ? out.h : self.h;
      if (pr.u.a) gl.uniform1i(pr.u.a, 0); if (pr.u.b) gl.uniform1i(pr.u.b, 1);
      if (pr.u.size) gl.uniform2f(pr.u.size, w, h); if (pr.u.dir) gl.uniform2f(pr.u.dir, dir[0] / w, dir[1] / h);
      if (pr.u.k) gl.uniform4fv(pr.u.k, k); if (pr.u.k2) gl.uniform4f(pr.u.k2, e.gain || 1, 0, 0, 0); gl.drawArrays(gl.TRIANGLES, 0, 3);
    };
    if (glow) {
      pass('bright', BRIGHT, g[0], [last.tex], [P.bloom_threshold || 0.6, 0, 0, 0]);
      for (i = 1; i <= 2; i++) { pass('blur', BLUR, g[1], [g[0].tex], null, [i, 0]); pass('blur', BLUR, g[0], [g[1].tex], null, [0, i]); }
    }
    pass('final', FINAL, null, [last.tex, glow ? g[0].tex : this.none],
      [glow * (0.7 + (f.rms || 0) * 0.6), P.enabled && P.vignette_enabled !== false ? (P.vignette === undefined ? 0.3 : P.vignette) : 0,
        P.enabled && P.ca_enabled !== false ? (P.ca_intensity || 0) * (f.onset || 0) * 0.04 : 0, P.enabled && P.tonemap !== 'linear' ? 1 : 0]);
  };
  window.CadenceFosfora = Fosfora;
})();
