#!/usr/bin/env python3
"""Tomas -> puntos clave (T, 226) en el orden del modelo (POSE100 | LH63 | RH63).

Dos fuentes:
  - .csv (tomas de la app desde el 20-dic-2026): la app YA calculó los puntos en el teléfono con el
    mismo MediaPipe que usa al reconocer, y nunca sube video. El CSV tiene el formato de la tesis
    (sin encabezado, 230 columnas: VIDEO_SAMPLE, CLASSIFICATION, FRAME, TIMESTAMP, RH63, LH63, POSE100);
    aquí solo se reordena a POSE | LH | RH. La proporción de la imagen viene de {id}.meta.json (sync_azure.py).
  - .mp4 (carga inicial S-BASE0 y tomas antiguas): se extrae con el preprocesamiento original:

Referencia (contracts/model_contract.v1.json -> landmarker y tesis, cuaderno 02.46):
  mediapipe 0.9.2.1, mp.solutions.holistic.Holistic(min_detection_confidence=0.85,
  min_tracking_confidence=0.25, model_complexity=0); BGR -> RGB; por cuadro:
  POSE100 (landmarks 0-24, x y z visibility) | LH63 | RH63; bloque ausente = ceros.

Se guarda la secuencia COMPLETA del clip (todos los cuadros, float32). Las ventanas de 30
se arman después (dataset.py), igual que la app: solo cuadros con pose y al menos una mano.

Uso:
  python ml/pipeline/extract.py VIDEO.mp4|TOMA.csv [...] --out DIR   # un .npy por archivo
  python ml/pipeline/extract.py --tree RAIZ --out DIR                 # recorre RAIZ/**.mp4 y **.csv (respeta subcarpetas)
Es incremental: si el .npy ya existe y su .json registra el mismo SHA-256 de la fuente, no se repite.
"""
import argparse
import hashlib
import json
import os
import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np

HOLISTIC = dict(min_detection_confidence=0.85, min_tracking_confidence=0.25, model_complexity=0)
REFERENCE_MEDIAPIPE = "0.9.2.1"


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def keypoints_from_results(r):
    pose = (np.array([[l.x, l.y, l.z, l.visibility] for i, l in enumerate(r.pose_landmarks.landmark) if i < 25]).flatten()
            if r.pose_landmarks else np.zeros(100))
    lh = np.array([[l.x, l.y, l.z] for l in r.left_hand_landmarks.landmark]).flatten() if r.left_hand_landmarks else np.zeros(63)
    rh = np.array([[l.x, l.y, l.z] for l in r.right_hand_landmarks.landmark]).flatten() if r.right_hand_landmarks else np.zeros(63)
    return np.concatenate([pose, lh, rh]).astype(np.float32)


def extract_video(video):
    """Devuelve (frames (T,226) float32, info)."""
    import cv2
    import mediapipe as mp
    cap = cv2.VideoCapture(str(video))
    fps = cap.get(cv2.CAP_PROP_FPS) or 0.0
    w, h = cap.get(cv2.CAP_PROP_FRAME_WIDTH), cap.get(cv2.CAP_PROP_FRAME_HEIGHT)
    out = []
    with mp.solutions.holistic.Holistic(**HOLISTIC) as hol:
        while True:
            ok, frame = cap.read()
            if not ok:
                break
            img = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
            img.flags.writeable = False
            out.append(keypoints_from_results(hol.process(img)))
    cap.release()
    k = np.asarray(out, np.float32).reshape(-1, 226)
    valid = (k[:, :100].any(1) & k[:, 100:].any(1)) if len(k) else np.zeros(0, bool)
    info = {"frames": int(len(k)), "fps": float(fps), "width": int(w), "height": int(h),
            "image_aspect": float(h / w) if w else None,
            "valid_frames": int(valid.sum()), "valid_ratio": float(valid.mean()) if len(k) else 0.0,
            "mediapipe": mp.__version__, "holistic": HOLISTIC}
    return k, info


def csv_to_model_order(cols):
    """(T, 226) en orden de columnas de la tesis (RH | LH | POSE) -> orden del modelo (POSE | LH | RH)."""
    return np.concatenate([cols[:, 126:226], cols[:, 63:126], cols[:, 0:63]], axis=1)


def read_csv_take(path):
    """Devuelve (frames (T,226) float32 en orden del modelo, info)."""
    rows = [l.split(",") for l in Path(path).read_text().splitlines() if l.strip()]
    if not rows or any(len(r) != 230 for r in rows):
        raise ValueError(f"{path}: se esperaban 230 columnas por fila")
    k = csv_to_model_order(np.array([r[4:] for r in rows], np.float32))
    ts = np.array([float(r[3]) for r in rows])
    meta_path = Path(path).with_suffix(".meta.json")
    meta = json.loads(meta_path.read_text()) if meta_path.exists() else {}
    valid = k[:, :100].any(1) & k[:, 100:].any(1)
    dur = (ts[-1] - ts[0]) / 1000 if len(ts) > 1 else 0
    info = {"frames": int(len(k)), "fps": float((len(k) - 1) / dur) if dur > 0 else 0.0,
            "image_aspect": meta.get("image_aspect"), "camera": meta.get("camera"),
            "capture_source": meta.get("source"), "device": meta.get("device"),
            "valid_frames": int(valid.sum()), "valid_ratio": float(valid.mean()) if len(k) else 0.0,
            "source": "app_csv", "classification": rows[0][1]}
    return k, info


def _job(args):
    video, npy = args
    video, npy = Path(video), Path(npy)
    if video.suffix == ".csv":
        k, info = read_csv_take(video)
        npy.parent.mkdir(parents=True, exist_ok=True)
        np.save(npy, k)
        info.update(video=video.name, video_sha256=sha256(video))
        npy.with_suffix(".json").write_text(json.dumps(info, indent=1))
        return str(npy), f"CSV de la app, {info['frames']} cuadros, válidos {info['valid_ratio']:.0%}"
    meta_path = npy.with_suffix(".json")
    digest = sha256(video)
    if npy.exists() and meta_path.exists():
        try:
            if json.loads(meta_path.read_text()).get("video_sha256") == digest:
                return str(npy), "cached"
        except ValueError:
            pass
    os.environ.setdefault("TF_CPP_MIN_LOG_LEVEL", "3")
    k, info = extract_video(video)
    npy.parent.mkdir(parents=True, exist_ok=True)
    np.save(npy, k)
    info.update(video=video.name, video_sha256=digest)
    meta_path.write_text(json.dumps(info, indent=1))
    return str(npy), f"{info['frames']} cuadros, válidos {info['valid_ratio']:.0%}"


def plan(videos, tree, out):
    out = Path(out)
    jobs = []
    if tree:
        root = Path(tree)
        for v in sorted([*root.rglob("*.mp4"), *root.rglob("*.csv")]):
            jobs.append((v, out / v.relative_to(root).with_suffix(".npy")))
    for v in videos:
        jobs.append((Path(v), out / (Path(v).stem + ".npy")))
    return jobs


def run(jobs, workers=None):
    workers = workers or max(1, min(8, (os.cpu_count() or 2) - 2))
    if any(Path(a).suffix == ".mp4" for a, _ in jobs):
        import mediapipe as mp
        if mp.__version__ != REFERENCE_MEDIAPIPE:
            print(f"AVISO: mediapipe {mp.__version__}; la referencia del entrenamiento es {REFERENCE_MEDIAPIPE}", file=sys.stderr)
    done = 0
    with ProcessPoolExecutor(workers) as ex:
        for path, msg in ex.map(_job, [(str(a), str(b)) for a, b in jobs]):
            done += 1
            print(f"[{done}/{len(jobs)}] {Path(path).name}: {msg}", flush=True)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("videos", nargs="*")
    ap.add_argument("--tree")
    ap.add_argument("--out", required=True)
    ap.add_argument("--workers", type=int)
    a = ap.parse_args()
    jobs = plan(a.videos, a.tree, a.out)
    if not jobs:
        sys.exit("No hay videos ni CSV.")
    run(jobs, a.workers)


if __name__ == "__main__":
    main()
