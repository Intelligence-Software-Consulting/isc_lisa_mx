#!/usr/bin/env python3
"""¿Cuántos clips sintéticos por toma conviene? Ablación con evaluación dejando signantes fuera.

Todas las condiciones usan la misma arquitectura, normalización v2, aumento en línea en espacio de
puntos clave y el mismo número de pasos de entrenamiento; solo cambia cuántas variantes sintéticas
(videos de la tesis _002.._NNN, ya procesados en LSM_DATA_03_PREP_NP/v46) acompañan al original.
Prueba: 10 videos de oraciones de SUJETO_1..4 (nunca vistos) + 6 del signante base.

  python ml/pipeline/experiments/ablation_sinteticos.py [--seeds 0 1 2] [--steps 4000]
"""
import argparse, json, sys, time
from pathlib import Path
import numpy as np
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import dataset as D, train as T, evaluate as E  # noqa: E402

ROOT = HERE.parents[2]
DATA = ROOT / "ml" / "_data"


def base_clips():
    return [(c["label"], np.load(c["path"])) for c in D.scan_clips(DATA / "keypoints" / "vocabulario") if c["signer"] == D.BASE_SIGNER]


def make_pool(cond, clips, v46):
    pool = D.Pool()
    if cond == "fija":
        W = [(l, D.to_window(k)) for l, k in clips]
        pool.add_windows(np.stack([w for _, w in W]), [D.LABEL_INDEX[l] for l, _ in W], D.BASE_SIGNER)
        return pool
    for l, k in clips:
        pool.add_clip(k, l, D.BASE_SIGNER)
    n = int(cond)
    if n:
        X, y, s = v46
        sel = (s >= 2) & (s <= 1 + n)
        pool.add_windows(X[sel], y[sel], D.BASE_SIGNER)
    return pool


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--seeds", type=int, nargs="+", default=[0, 1, 2])
    ap.add_argument("--steps", type=int, default=4000)
    ap.add_argument("--conds", nargs="+", default=["fija", "0", "10", "50", "200"])
    ap.add_argument("--out", default=str(DATA / "experiments" / "ablation_sinteticos.json"))
    a = ap.parse_args()
    out = Path(a.out); out.parent.mkdir(parents=True, exist_ok=True)
    res = json.loads(out.read_text()) if out.exists() else {}
    clips = base_clips()
    v46 = D.load_v46(Path.home() / "PhD", 201, DATA / "cache")
    for cond in a.conds:
        for seed in a.seeds:
            key = f"{cond}|{seed}|{a.steps}"
            if key in res:
                continue
            t = time.time()
            pool = make_pool(cond, clips, v46)
            m = T.train(pool, log=lambda *x: None, steps=a.steps, seed=seed)
            r = E.story_eval(E.keras_predictor(m), DATA / "eval_kp", T.PREPROCESSING)
            res[key] = {thr: {g: r[thr][g] for g in ("base", "otros")} for thr in ("0.8", "0.9")}
            res[key]["items"] = len(pool.fixed) + len(pool.clips)
            o8, o9 = r["0.8"]["otros"], r["0.9"]["otros"]
            print(f"{cond:>5s} semilla {seed}: otros {o8['aciertos']}/70 @0.8 (prec {o8['precision']:.2f}) "
                  f"{o9['aciertos']}/70 @0.9 (prec {o9['precision']:.2f}) | base {r['0.8']['base']['aciertos']}/42 "
                  f"| {time.time() - t:.0f}s", flush=True)
            out.write_text(json.dumps(res, indent=1))
    print("\nResumen (media ± desv. de semillas, otros signantes, umbral 0.8 / 0.9):")
    for cond in a.conds:
        rows = [v for k, v in res.items() if k.split("|")[0] == cond and k.split("|")[2] == str(a.steps)]
        if not rows:
            continue
        f = lambda thr, g, key: np.array([r[thr][g][key] for r in rows], float)
        print(f"{cond:>5s}: {f('0.8','otros','aciertos').mean():.1f}±{f('0.8','otros','aciertos').std():.1f} /70  "
              f"prec {f('0.8','otros','precision').mean():.2f} | {f('0.9','otros','aciertos').mean():.1f}±{f('0.9','otros','aciertos').std():.1f} /70 "
              f"prec {f('0.9','otros','precision').mean():.2f} | base {f('0.8','base','aciertos').mean():.1f}/42  (n={len(rows)})")


if __name__ == "__main__":
    main()
