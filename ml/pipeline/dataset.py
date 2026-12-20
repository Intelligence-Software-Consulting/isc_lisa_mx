"""Fuentes de datos para entrenar: base de la tesis (MSL-150 v46) + clips de signantes.

Cada fuente se convierte en "items" con (clase, signante, origen). Un item es:
  - una ventana fija (30, 226) cruda de MediaPipe (las secuencias v46 de la tesis), o
  - un clip completo (T, 226); al muestrear se recorta una ventana de 30 cuadros válidos al azar.

El muestreo del entrenamiento es balanceado en dos niveles (ver Pool.sample):
  clase al azar -> signante al azar entre los que tienen esa clase -> item al azar.
Así un signante con muchas tomas (o con 800 variantes sintéticas) no pesa más que otro con 3:
la cantidad de datos de un signante aporta variedad, no volumen.
"""
import json
import os
import re
from collections import defaultdict
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
LABELS = [l["id"] for l in json.load(open(ROOT / "contracts" / "labels.v1.json"))["labels"]]
LABEL_INDEX = {l: i for i, l in enumerate(LABELS)}
WIN = 30
BASE_SIGNER = "S-BASE0"


REF_ASPECT = 9 / 16  # alto/ancho de los videos de la tesis (norm.ASPECT)
Y_COLS = np.r_[np.arange(1, 100, 4), np.arange(101, 163, 3), np.arange(164, 226, 3)]


def to_reference_aspect(k, aspect):
    """La normalización (norm.py) supone imagen 16:9 horizontal. Un clip con otra proporción
    (p. ej. vertical, alto/ancho 16/9) se lleva al mismo espacio escalando y por aspect/REF_ASPECT:
    la normalización es invariante a traslación, así que el resultado es idéntico a normalizar con
    su propia proporción (como hace la app con ModelInput.imageAspect)."""
    if not aspect or abs(aspect - REF_ASPECT) < 1e-3:
        return k
    k = k.copy()
    k[:, Y_COLS] *= aspect / REF_ASPECT
    return k


def load_clip(c):
    """Cuadros (T,226) de un item de scan_clips, ya en la proporción de referencia."""
    k = np.load(c["path"])
    meta = Path(c["path"]).with_suffix(".json")
    aspect = json.loads(meta.read_text()).get("image_aspect") if meta.exists() else None
    return to_reference_aspect(k, aspect)


def valid_mask(k):
    """Misma regla de admisión que la app y la tesis: pose presente y al menos una mano."""
    return k[:, :100].any(1) & k[:, 100:].any(1)


def to_window(frames, rng=None, min_valid=15):
    """Ventana de 30 cuadros válidos de un clip. Si hay más, recorte al azar (o central sin rng);
    si hay entre min_valid y 29, re-muestreo al vecino más cercano. None si no alcanza."""
    v = frames[valid_mask(frames)]
    n = len(v)
    if n >= WIN:
        s = (n - WIN) // 2 if rng is None else int(rng.integers(0, n - WIN + 1))
        return v[s:s + WIN]
    if n >= min_valid:
        return v[np.round(np.linspace(0, n - 1, WIN)).astype(int)]
    return None


# ---------------------------------------------------------------- base de la tesis (v46)
def load_v46(phd_dir, per_word, cache_dir=None, first=1):
    """Secuencias v46 ya preprocesadas en la tesis: LSM_DATA_03_PREP_NP/v46/{palabra}/{n}/{0..29}.npy.
    n=1 es el video original (_001); n>=2 son los videos sintéticos (_002...). per_word=1 -> solo originales.
    Devuelve X (N,30,226) float32, y (N,), seq (N,) número de secuencia."""
    src = Path(phd_dir) / "LSM_DATA_03_PREP_NP" / "v46"
    cache = Path(cache_dir) / f"v46_first{first}_n{per_word}.npz" if cache_dir else None
    if cache and cache.exists():
        d = np.load(cache)
        return d["X"], d["y"], d["seq"]
    from concurrent.futures import ThreadPoolExecutor

    def one(args):
        label, n = args
        p = src / label / str(n)
        fr = [p / f"{i}.npy" for i in range(WIN)]
        if not all(f.exists() for f in fr):
            return None
        return label, n, np.stack([np.load(f, allow_pickle=True).astype(np.float32) for f in fr])

    jobs = [(l, n) for l in LABELS for n in range(first, first + per_word)]
    X, y, seq = [], [], []
    with ThreadPoolExecutor(16) as ex:
        for r in ex.map(one, jobs):
            if r is None:
                continue
            X.append(r[2]); y.append(LABEL_INDEX[r[0]]); seq.append(r[1])
    X, y, seq = np.stack(X), np.array(y), np.array(seq)
    if cache:
        cache.parent.mkdir(parents=True, exist_ok=True)
        np.savez(cache, X=X, y=y, seq=seq)
    return X, y, seq


# ---------------------------------------------------------------- clips de signantes
CLIP_RE = re.compile(r"^(?P<label>.+?)__(?P<signer>S-[0-9A-Z]+)__t(?P<take>\d+)__(?P<tag>[^.]+)$")


def scan_clips(kp_root, exclude=None):
    """Recorre keypoints/vocabulario/{palabra}/{signante}/*.npy (salida de extract.py) y
    devuelve una lista de dicts: label, signer, take, path. exclude: rutas relativas a omitir (rechazadas)."""
    root = Path(kp_root)
    exclude = set(exclude or [])
    out = []
    for f in sorted(root.glob("*/*/*.npy")):
        rel = str(f.relative_to(root))
        if rel in exclude or rel.replace(".npy", ".mp4") in exclude or rel.replace(".npy", ".csv") in exclude:
            continue
        m = CLIP_RE.match(f.stem)
        label, signer = f.parent.parent.name, f.parent.name
        if label not in LABEL_INDEX:
            continue
        out.append({"label": label, "signer": signer, "take": int(m["take"]) if m else 0, "path": str(f), "rel": rel})
    return out


class Pool:
    """Conjunto de items muestreables con balance clase -> signante -> item."""

    def __init__(self):
        self.fixed = []   # (clase, signante, ventana)
        self.clips = []   # (clase, signante, cuadros)
        self.index = defaultdict(lambda: defaultdict(list))  # clase -> signante -> [("f"|"c", i)]

    def add_windows(self, X, y, signer, origin="v46"):
        for x, c in zip(X, y):
            self.index[int(c)][signer].append(("f", len(self.fixed)))
            self.fixed.append((int(c), signer, x))

    def add_clip(self, frames, label, signer):
        if to_window(frames) is None:
            return False
        c = LABEL_INDEX[label]
        self.index[c][signer].append(("c", len(self.clips)))
        self.clips.append((c, signer, frames))
        return True

    def classes(self):
        return sorted(self.index)

    def signers(self):
        return sorted({s for d in self.index.values() for s in d})

    def summary(self):
        per_signer = defaultdict(lambda: [0, 0, set()])
        for c, d in self.index.items():
            for s, items in d.items():
                per_signer[s][0] += sum(1 for t, _ in items if t == "f")
                per_signer[s][1] += sum(1 for t, _ in items if t == "c")
                per_signer[s][2].add(c)
        return {s: {"ventanas_fijas": a, "clips": b, "palabras": len(cs)} for s, (a, b, cs) in sorted(per_signer.items())}

    def sample(self, n, rng):
        cls = self.classes()
        X = np.empty((n, WIN, 226), np.float32)
        y = np.empty(n, np.int64)
        for i in range(n):
            c = cls[int(rng.integers(len(cls)))]
            by_s = self.index[c]
            s = list(by_s)[int(rng.integers(len(by_s)))]
            kind, j = by_s[s][int(rng.integers(len(by_s[s])))]
            if kind == "f":
                X[i] = self.fixed[j][2]
            else:
                X[i] = to_window(self.clips[j][2], rng)
            y[i] = c
        return X, y
