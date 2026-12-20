#!/usr/bin/env python3
"""Pipeline on-premise de LISA Mx: de los clips en la nube a un modelo candidato para la app.

  1. sync      descarga incremental desde Azure (solo lectura)                  sync_azure.py
  2. extract   CSV de la app -> (T,226); video antiguo/S-BASE0 -> mediapipe 0.9.2.1  extract.py
  3. train     base de la tesis + signantes, aumento en línea                    train.py
  4. evaluate  historias SUJETO_1-4 + signantes reservados, contra el modelo vigente evaluate.py
  5. final     re-entrena con TODOS los signantes (mismo número de pasos)
  6. export    pesos para la app + paridad NumPy/Keras                           export.py (--promote aparte)

Uso típico (en el entorno conda `tensorflow`: TF 2.13 + mediapipe 0.9.2.1):
  python ml/pipeline/run.py                 # todo, sin promover
  python ml/pipeline/run.py --offline       # sin Azure, con lo ya descargado
  python ml/pipeline/export.py ml/_data/models/<versión>/final.h5 --promote   # tras revisar el reporte

Datos en ml/_data (o LISA_DATA_DIR), fuera de Git:
  raw/vocabulario/...      CSV de puntos de la app (+ .meta.json) y videos antiguos de la nube
  keypoints/vocabulario/   secuencias (T,226) .npy (del CSV o re-extraídas del video)
  cache/                   secuencias v46 de la tesis empaquetadas
  models/<versión>/        candidate.h5, final.h5, reporte.md, reporte.json, export/
  models/registry.json     modelo vigente (el que usa la app) y su evaluación
"""
import argparse
import json
import os
import subprocess
import sys
import zlib
from datetime import datetime
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(HERE))
import dataset as D  # noqa: E402

DATA = Path(os.environ.get("LISA_DATA_DIR", ROOT / "ml" / "_data"))
PHD = Path(os.environ.get("LISA_PHD_DIR", Path.home() / "PhD"))
CURRENT_MODEL = ROOT / "ml" / "experimental" / "v2normaug_ep20.h5"   # modelo de la app al 18-dic-2026

# Decisión respaldada por evaluations/sinteticos_por_toma_2026-12-18.md (ablación leave-signer-out):
SYNTH_PER_CLIP = 0           # variantes sintéticas v46 por palabra del signante base. 0 = solo el video original:
                             # el aumento en línea ya las sustituye (10, 50 y 200 no mejoran a signantes nuevos)
STEPS = 4000                 # pasos de entrenamiento (lotes de 128); se escala con el número de signantes
HOLDOUT_FRACTION = 0.2       # fracción de signantes de la comunidad reservada para evaluar


def sh(args):
    print("$", " ".join(str(a) for a in args), flush=True)
    subprocess.run([str(a) for a in args], check=True)


def holdout_signers(signers, fraction, explicit):
    if explicit:
        return sorted(set(explicit) & set(signers))
    # determinista: el mismo signante cae siempre del mismo lado (hash estable del código)
    ranked = sorted(signers, key=lambda s: zlib.crc32(s.encode()))
    k = int(round(len(signers) * fraction)) if len(signers) >= 3 else 0
    return sorted(ranked[:k])


def build_pool(clips, synth, exclude=()):
    pool = D.Pool()
    for c in clips:
        if c["signer"] in exclude:
            continue
        pool.add_clip(D.load_clip(c), c["label"], c["signer"])
    if synth:
        X, y, s = D.load_v46(PHD, 1 + synth, DATA / "cache")
        sel = (s >= 2) & (s <= 1 + synth)
        pool.add_windows(X[sel], y[sel], D.BASE_SIGNER)
    return pool


def evaluate_model(predict, clips_holdout, prep):
    import evaluate as E
    st = E.story_eval(predict, DATA / "eval_kp", prep)
    ce = E.clip_eval(predict, [(c["label"], c["signer"], D.load_clip(c)) for c in clips_holdout], prep) if clips_holdout else None
    return {"historias": {t: {g: st[t][g] for g in ("base", "otros")} for t in st}, "signantes_reservados": ce}


def fmt(ev):
    o, b = ev["historias"]["0.8"]["otros"], ev["historias"]["0.8"]["base"]
    s = f"historias otros {o['aciertos']}/{o['palabras']} ({o['recall']:.0%}, prec. {o['precision']:.2f}), base {b['aciertos']}/{b['palabras']}"
    if ev["signantes_reservados"]:
        r = ev["signantes_reservados"]
        s += f"; reservados {r['exactitud_clip']:.0%} por clip ({r['clips']} clips), {r['exactitud_ventana']:.0%} por ventana"
    return s


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--offline", action="store_true", help="no consultar Azure")
    ap.add_argument("--synth", type=int, default=SYNTH_PER_CLIP)
    ap.add_argument("--steps", type=int, default=None)
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument("--holdout", nargs="*", help="signantes a reservar (por defecto, 20 %% determinista)")
    ap.add_argument("--skip-final", action="store_true")
    ap.add_argument("--tag", default="")
    a = ap.parse_args()
    py = sys.executable

    # 1-2. sincronizar y extraer
    if not a.offline:
        sh([py, HERE / "sync_azure.py", "--data", DATA])
    raw = DATA / "raw" / "vocabulario"
    if raw.exists():
        sh([py, HERE / "extract.py", "--tree", raw, "--out", DATA / "keypoints" / "vocabulario"])
    eval_videos = PHD / "LSM_DATA_07_VIDEOS_CASES"
    if not any((DATA / "eval_kp").glob("CASO_*.npy")) and eval_videos.exists():
        sh([py, HERE / "extract.py", *sorted(eval_videos.glob("*.mp4")), "--out", DATA / "eval_kp"])

    import train as T
    import evaluate as E
    from tfsetup import tf as _tf
    tf = _tf()

    rej = DATA / "revision" / "rechazados.txt"
    clips = D.scan_clips(DATA / "keypoints" / "vocabulario",
                         exclude=[l.strip().split("vocabulario/")[-1] for l in rej.read_text().splitlines()
                                  if l.strip() and not l.startswith("#")] if rej.exists() else None)
    community = sorted({c["signer"] for c in clips} - {D.BASE_SIGNER})
    held = holdout_signers(community, HOLDOUT_FRACTION, a.holdout)
    steps = a.steps or int(STEPS * max(1.0, (1 + len(community)) ** 0.5))
    version = datetime.now().strftime("%Y%m%d-%H%M") + f"_{1 + len(community)}s" + (f"_{a.tag}" if a.tag else "")
    out = DATA / "models" / version
    out.mkdir(parents=True, exist_ok=True)
    print(f"\nSignantes: base + {len(community)} de la comunidad; reservados para evaluar: {held or '—'}; "
          f"sintéticos por toma base: {a.synth}; pasos: {steps}; versión {version}", flush=True)

    # 3-4. candidato sin los reservados, evaluado contra el vigente
    held_clips = [c for c in clips if c["signer"] in held]
    pool = build_pool(clips, a.synth, exclude=held)
    cand = T.train(pool, out / "candidate.h5", steps=steps, seed=a.seed)
    ev_c = evaluate_model(E.keras_predictor(cand), held_clips, T.PREPROCESSING)
    cur = tf.keras.models.load_model(CURRENT_MODEL, compile=False) if CURRENT_MODEL.exists() else None
    ev_v = evaluate_model(E.keras_predictor(cur), held_clips, T.PREPROCESSING) if cur is not None else None
    print("Candidato:", fmt(ev_c)); print("Vigente:  ", fmt(ev_v) if ev_v else "—")

    def score(ev):
        r = ev["signantes_reservados"]
        return (r["exactitud_clip"] if r else 0.0, ev["historias"]["0.8"]["otros"]["recall"])
    better = ev_v is None or score(ev_c) >= score(ev_v)

    # 5. modelo final con todos los signantes
    final = None
    if not a.skip_final:
        if held:
            pool_all = build_pool(clips, a.synth)
            final = T.train(pool_all, out / "final.h5", steps=steps, seed=a.seed)
        else:  # sin reservados, el candidato ya vio todos los datos: es el final
            import shutil
            shutil.copy2(out / "candidate.h5", out / "final.h5")
            shutil.copy2(out / "candidate.meta.json", out / "final.meta.json")
            final = cand
        for name in ("candidate", "final"):
            m = json.loads((out / f"{name}.meta.json").read_text())
            m["model_id"] = f"lisa-{version}-lstm-64-128-v2norm"
            (out / f"{name}.meta.json").write_text(json.dumps(m, indent=1, ensure_ascii=False))

    report = {"version": version, "signers": {"base": D.BASE_SIGNER, "community": community, "holdout": held},
              "synth_per_clip": a.synth, "steps": steps, "candidate": ev_c, "current": ev_v,
              "current_model": str(CURRENT_MODEL), "candidate_better": better, "data": pool.summary()}
    (out / "reporte.json").write_text(json.dumps(report, indent=1, ensure_ascii=False))
    lines = [f"# Corrida {version}", "",
             f"- Signantes: base + {len(community)} de la comunidad. Reservados para evaluar: {', '.join(held) or 'ninguno (aún no hay suficientes)'}.",
             f"- Sintéticos por toma del signante base: {a.synth}. Pasos: {steps}.",
             f"- Candidato (sin reservados): {fmt(ev_c)}",
             f"- Vigente ({CURRENT_MODEL.name}): {fmt(ev_v) if ev_v else '—'}",
             f"- ¿Candidato igual o mejor que el vigente? **{'sí' if better else 'no'}**", ""]
    if final is not None and better:
        lines.append(f"Para publicarlo: `python ml/pipeline/export.py {out / 'final.h5'} --promote`")
    (out / "reporte.md").write_text("\n".join(lines))
    print("\n".join(lines))

    # 6. exportar (sin promover)
    if final is not None:
        sh([py, HERE / "export.py", out / "final.h5"])


if __name__ == "__main__":
    main()
