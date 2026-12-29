"""Turns Fosfora's fragment-shader visuals (WGSL) into GLSL ES 3.00 for the visualizer page.

  python3 -I scripts/fosfora-convert.py <fosfora checkout> <naga binary> <out.js>

Fosfora is by Kevin Raymond, MIT or Apache-2.0: https://github.com/kevinraymond/fosfora
Only effects made of plain fragment passes are taken: WebGL has no compute shaders.
"""
import json, os, re, subprocess, sys, tempfile

SRC, NAGA, OUT = sys.argv[1:4]
WANT = ("aurora beam chromatica drift frost iris lumen plateau prism protea pulse shards storm "
        "sumi tunnel").split()  # strata is too heavy for phones
# Some are made for a dark stage; a phone screen wants more light.
GAIN = {"storm": 3.0, "drift": 1.9, "tunnel": 1.7, "chromatica": 1.6, "sumi": 1.4, "protea": 1.3}
rd = lambda p: open(os.path.join(SRC, p), encoding="utf-8").read()
loader = rd("crates/fosfora-app/src/effect/loader.rs")
block = re.search(r'const UNIFORM_BLOCK: &str = r?#*"(.*?)"#*;', loader, re.S).group(1)
libs = [f for f in re.findall(r'"(shaders/lib/[a-z_]+\.wgsl)"', loader.split("LIB_FILENAMES")[1].split("];")[0])]
lib = "\n".join(rd("assets/" + f) for f in libs)

def inputs(n):
    s = ""
    for i in range(n):
        s += (f"@group(0) @binding({7+2*i}) var input{i}_tex: texture_2d<f32>;\n"
              f"@group(0) @binding({8+2*i}) var input{i}_sampler: sampler;\n"
              f"fn input{i}(uv: vec2f) -> vec4f {{ return textureSampleLevel(input{i}_tex, input{i}_sampler, uv, 0.0); }}\n")
    return s

def translate(shader, n):
    src = rd("assets/shaders/" + shader)
    full = inputs(n) + (block if not re.search(r"^\s*struct PhosphorUniforms", src, re.M) else "") + "\n" + lib + "\n" + src
    with tempfile.TemporaryDirectory() as d:
        a, b = os.path.join(d, "a.wgsl"), os.path.join(d, "a.frag")
        open(a, "w").write(full)
        r = subprocess.run([NAGA, "--profile", "es300", "--entry-point", "fs_main", "--shader-stage", "frag",
                            "--input-kind", "wgsl", "--compact", a, b], capture_output=True, text=True)
        if not os.path.exists(b):
            raise RuntimeError(shader + ": " + (r.stderr or r.stdout)[-1500:])
        return re.sub(r"[ \t]+\n", "\n", re.sub(r"\n[ \t]+", "\n", open(b).read()))

shaders, effects = {}, []
for e in WANT:
    d = json.loads(rd(f"assets/effects/{e}.pfx"))
    passes = d.get("passes") or [{"name": "main", "shader": d["shader"], "feedback": True}]
    params, rates = [], []
    where = {}
    for p in d.get("inputs", []):
        v = p.get("default", 0)
        v = [float(x) for x in v] if isinstance(v, list) else [float(v)]
        where[p["name"]] = (len(params), len(v))
        params += v
    for r in d.get("rates") or []:
        name, period = (r, False) if isinstance(r, str) else (r["param"], r.get("period", False))
        at, n = where[name]
        rates += [[at + i, 1 if period else 0] for i in range(n)]
    try:
        ps = []
        for p in passes:
            n = len(p.get("inputs") or []) + len(p.get("prev_inputs") or [])
            key = f"{p['shader']}#{n}"
            if key not in shaders:
                shaders[key] = translate(p["shader"], n)
            ps.append({"name": p["name"], "shader": key, "scale": p.get("scale", 1), "in": p.get("inputs") or [],
                       "prev": p.get("prev_inputs") or [], "times": p.get("iterations", 1)})
        effects.append({"name": d["name"], "passes": ps, "params": params, "rates": rates, "post": d.get("postprocess") or {}, "gain": GAIN.get(e, 1.0)})
        print("ok  ", d["name"], len(params) + len(rates))
    except RuntimeError as x:
        print("FAIL", d["name"], x)

lic = rd("LICENSE-MIT")
with open(OUT, "w") as f:
    f.write("/* Visuals from Fosfora (https://github.com/kevinraymond/fosfora), translated to WebGL by scripts/fosfora-convert.py.\n\n"
            + lic + "*/\n")
    f.write("window.FOSFORA = " + json.dumps({"shaders": shaders, "effects": effects}, separators=(",", ":")) + ";\n")
print(len(effects), "effects,", os.path.getsize(OUT) // 1024, "KB")
