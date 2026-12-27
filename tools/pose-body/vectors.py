"""python vectors.py <folder with measure.py and figure.py> <out.json.gz>   what BodyMeasureTest compares the Kotlin port with: drawn figures with
known bodies, their outline and made-up clothes labels, and what the Python says about them. No model and no picture of anybody.
The folder is the study's `round3` (docs/POSE-BODY.md)."""
import gzip, json, sys
from concurrent.futures import ProcessPoolExecutor
import numpy as np
sys.dont_write_bytecode = True; sys.path.insert(0, sys.argv[1])
import types
# ⚠ figure.py moves the head after it has overwritten the floor's row (its `mv` reads `soles` late), so on a measured body the face lies too high on
# the head. The app has it where the head is; here the line is put right before anything is drawn.
src = open(sys.argv[1] + "/figure.py", encoding="utf-8").read(); late = "; head = head and (head[0], mv(head[1]), *head[2:])"; joints = "Q = np.stack([mv(A(*q, 0))[:2] for q in Q])"
if late in src: assert src.count(late) == 1 and src.count(joints) == 1; src = src.replace(late, "").replace(joints, joints + late)
F = types.ModuleType("figure"); F.__file__ = sys.argv[1] + "/figure.py"; sys.modules["figure"] = F; exec(compile(src, F.__file__, "exec"), F.__dict__)
import cv2, measure as M
num = lambda v: None if v != v else round(float(v), 6)


def rle(m):
    f = np.concatenate([[False], m.reshape(-1), [False]]); e = np.flatnonzero(f[1:] != f[:-1]); return e.tolist()


def body(**k): return {**F.NEUTRAL, "cloth": [], **k}
SHAPES = dict(plain=body(), round=body(w_waist=1.7, w_hip=1.45, w_chest=1.25, r_ua=1.35, r_fa=1.2, r_th=1.35, r_sn=1.2, thigh=.9, shin=.88, trunk=1.05),
              broad=body(sh=1.2, w_chest=1.3, w_waist=1.25, w_hip=1.1, r_ua=1.5, r_fa=1.4, ua=1.05, hw=1.1, hh=.95),
              skirt=body(cloth=[[.25, .13, .04], [.5, .15, .04], [.9, .17, .04]], hip=1.1, w_waist=.95),
              strong=body(sh=1.08, w_chest=1.45, w_waist=1.4, w_hip=1., r_ua=1.95, r_fa=1.75, r_th=1.75, r_sn=1.55, b_ua=2.5, b_fa=2.1, b_th=2.1, b_sn=1.85, e_ua=1.6, e_fa=1.5, e_th=1.2, e_sn=1.2, headneck=.92, hh=.8), thin=body(w_waist=.8, w_hip=.85, r_th=.8, thigh=1.08, shin=1.08))


LIMBS = ("ua", "fa", "th", "sn"); MUSCLE = tuple("b_" + k for k in LIMBS) + tuple("e_" + k for k in LIMBS)
def muscle(f):
    """The app holds a limb's thickest part and its end as shares of the limb's own width."""
    return {**{"b_" + k: num(max(1, f["b_" + k] / f["r_" + k])) for k in LIMBS}, **{"e_" + k: num(min(1, f["e_" + k] / f["r_" + k])) for k in LIMBS}}


def person(shape, w=512, h=1024, dy=0, bend=0., grid=128, wear=True, leak=0, spikes=0):
    R = np.random.default_rng(7)
    J = F.ready("standing", w, h, .84); J[:, 1] += dy
    if bend: J[9, 0] -= bend; J[12, 0] += bend
    _, m, Q = F.figure(J, SHAPES[shape], w=w, h=h); p = np.zeros((133, 3)); p[:, 2] = .1
    for i, b in enumerate(M.BODY):
        if b >= 0: p[b] = [Q[i][0] + R.normal(0, 1.5), Q[i][1] + R.normal(0, 1.5), .85]
    k = F.tall_of(J); hd = (Q[16] + Q[17]) / 2; hh, hw = SHAPES[shape]["hh"] * k, SHAPES[shape]["hw"] * k; p[31] = [hd[0], hd[1] + .076 * hh, .8]
    for i in range(23, 40): a = np.pi * (i - 23) / 16; p[i] = [hd[0] - np.cos(a) * .05 * hw, hd[1] + np.sin(a) * .076 * hh, .8]
    for i, s in ((17, 13), (18, 13), (19, 13), (20, 10), (21, 10), (22, 10)): p[i] = [Q[s][0], Q[s][1] + .04 * k, .7]
    lab = np.zeros((grid, grid), int); y, x = np.mgrid[0:grid, 0:grid]; X, Y = (x + .5) * w / grid, (y + .5) * h / grid; on = cv2.resize(m.astype(np.float32), (grid, grid), interpolation=cv2.INTER_AREA) > .3
    hips, knee, ank = Q[8][1], Q[9][1], Q[10][1]; lab[on] = 4; lab[on & (Y > hips)] = 7 if shape == "skirt" else 6; lab[on & (Y > (knee if shape == "skirt" else ank))] = 12 if shape == "skirt" else 9; lab[on & (Y < Q[1][1])] = 11; lab[on & (Y < hd[1] - .03 * k)] = 2
    if leak: m = m.copy(); y0 = int(Q[2][1]); m[y0:y0 + 5 * leak, int(Q[6][0]):int(Q[6][0]) + leak] = True   # the background beside an arm taken for the person
    if spikes:   # two locks of hair that stand up
        m = m.copy(); y1, half = int(hd[1] - .06 * k), .02 * k
        for sd in (-1, 1): m[max(0, y1 - spikes):y1, int(hd[0] + sd * .035 * k - half):int(hd[0] + sd * .035 * k + half)] = True
    if shape == "broad": lab[on & (Y < hd[1] - .06 * k)] = 1
    pr = np.full((18, grid, grid), .1 / 17); np.put_along_axis(pr, lab[None], .9, 0); full = np.stack([cv2.resize(c.astype(np.float32), (w, h), interpolation=cv2.INTER_LINEAR) for c in pr]) if wear else None
    r = M.read(p, m, full); o = dict(w=w, h=h, points=np.round(p, 4).reshape(-1).tolist(), mask=rle(m), grid=grid, labels="".join(chr(65 + v) for v in lab.reshape(-1)) if wear else None, why=r["why"])
    if "share" in r:
        s = r["share"]; o.update(share={k: num(s[k]) for k in M.LEN + M.WID + MUSCLE}, cloth=[[num(v) for v in c] for c in s["cloth"]], hem=num(s.get("hem", 0)), height=num(r["height"])); f, note = M.factors(s); o["factors"] = {**{k: num(f[k]) for k in M.LEN + M.WID}, **muscle(f)}; o["factorCloth"] = [[num(v) for v in c] for c in f["cloth"]]
    return o


def figure(pose, shape, w, h, front=True):
    J = F.ready(pose, w, h); d, m, Q = F.figure(J, SHAPES[shape] if shape else None, w=w, h=h, front=front); o = dict(w=w, h=h, pose=pose, shape=shape, front=front, depth=d[8::16, 8::16].reshape(-1).tolist()); return {**o, "mask": rle(m), "joints": np.round(Q, 3).tolist()} if shape else o


PEOPLE = [dict(shape="plain"), dict(shape="round"), dict(shape="broad"), dict(shape="skirt"), dict(shape="thin", wear=False), dict(shape="round", w=768, h=1152), dict(shape="skirt", dy=60),
          dict(shape="plain", dy=130), dict(shape="plain", dy=-150), dict(shape="plain", bend=110), dict(shape="round", leak=60), dict(shape="plain", leak=200), dict(shape="strong"), dict(shape="strong", spikes=70), dict(shape="strong", w=768, h=1152, wear=False)]
FIGURES = [(p, s, *z) for p in F.POSES if p not in ("walking_old", "walking_front") for s in ("round", "broad", "skirt", "strong", "thin") for z in (((512, 1024),) if s != "round" else ((512, 1024), (832, 832)))]
FIGURES += [(p, None, 512, 1024) for p in F.POSES if p not in ("walking_old", "walking_front")] + [(p, None, 512, 1024, False) for p in F.POSES if p not in ("walking", "walking_front")]
def job(a): return person(**a) if isinstance(a, dict) else figure(*a)


if __name__ == "__main__":
    with ProcessPoolExecutor(3) as ex: made = list(ex.map(job, PEOPLE + FIGURES))
    out = dict(people=made[:len(PEOPLE)], figures=made[len(PEOPLE):], shapes={k: {**{q: v[q] for q in M.LEN + M.WID}, **muscle(v), "cloth": v["cloth"]} for k, v in SHAPES.items()}, ruler={k: num(v) for k, v in M.ruler().items() if k in M.LEN + M.WID + MUSCLE})
    with gzip.GzipFile(sys.argv[2], "wb", mtime=0) as f: f.write(json.dumps(out, separators=(",", ":")).encode())
    for p in out["people"]: print(p["why"], p.get("hem"), {k: v for k, v in p.get("factors", {}).items() if k in ("w_waist", "w_hip", "sh", "r_th")})
