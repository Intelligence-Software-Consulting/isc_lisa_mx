#!/usr/bin/env python3
"""Prepara la "carga inicial": copia estandarizada del video ORIGINAL de cada palabra.

Origen:  ~/PhD/LSM_DATA/{palabra}/{palabra}_001.mp4   (los _002.. son aumentos y se ignoran)
Destino: carga_inicial/vocabulario/{palabra}/{signer}/{palabra}__{signer}__t01__baseline.mp4
         carga_inicial/manifest.csv y manifest.json

Estándar (contracts/contribution_contract.v1.json -> takes.video):
  mp4, H.264 High yuv420p, 1280x720, 25 fps constantes, sin audio, sin rotación, faststart.
  Si el original ya cumple, se remuxea sin recodificar (sin pérdida); si no, se recodifica.

Uso:
  python3 ml/scripts/preparar_carga_inicial.py [--src ~/PhD/LSM_DATA] [--out carga_inicial] [--signer S-BASE0]
"""
import argparse, csv, hashlib, json, os, subprocess, sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TARGET = {"codec": "h264", "profile": "High", "width": 1280, "height": 720, "pix_fmt": "yuv420p", "fps": "25/1"}


def probe(path):
    out = subprocess.run(
        ["ffprobe", "-v", "error", "-print_format", "json", "-show_streams", "-show_format", str(path)],
        check=True, capture_output=True, text=True).stdout
    j = json.loads(out)
    v = next(s for s in j["streams"] if s["codec_type"] == "video")
    rot = 0
    for sd in v.get("side_data_list", []):
        rot = int(sd.get("rotation", 0) or 0)
    rot = rot or int(v.get("tags", {}).get("rotate", 0) or 0)
    return {
        "codec": v["codec_name"], "profile": v.get("profile"), "width": v["width"], "height": v["height"],
        "pix_fmt": v.get("pix_fmt"), "fps": v["r_frame_rate"], "rotation": rot,
        "has_audio": any(s["codec_type"] == "audio" for s in j["streams"]),
        "duration": float(j["format"]["duration"]), "frames": int(v.get("nb_frames", 0) or 0),
    }


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def conforms(p):
    return all(p[k] == TARGET[k] for k in TARGET) and p["rotation"] == 0


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", default=str(Path.home() / "PhD" / "LSM_DATA"))
    ap.add_argument("--out", default=str(ROOT / "carga_inicial"))
    ap.add_argument("--signer", default="S-BASE0", help="código de signante del baseline MSL-150")
    a = ap.parse_args()

    src, out = Path(a.src), Path(a.out)
    labels = [l["id"] for l in json.load(open(ROOT / "contracts" / "labels.v1.json"))["labels"]]
    rows, errors = [], []
    for label in labels:
        orig = src / label / f"{label}_001.mp4"
        if not orig.exists():
            errors.append(f"{label}: falta {orig.name}")
            continue
        p = probe(orig)
        name = f"{label}__{a.signer}__t01__baseline.mp4"
        dst = out / "vocabulario" / label / a.signer / name
        dst.parent.mkdir(parents=True, exist_ok=True)
        if conforms(p):
            mode = "remux"
            cmd = ["ffmpeg", "-y", "-v", "error", "-i", str(orig), "-map", "0:v:0", "-c:v", "copy", "-an",
                   "-map_metadata", "-1", "-movflags", "+faststart", str(dst)]
        else:
            mode = "reencode"
            cmd = ["ffmpeg", "-y", "-v", "error", "-i", str(orig), "-map", "0:v:0", "-an",
                   "-vf", "scale=1280:720:force_original_aspect_ratio=decrease,pad=1280:720:(ow-iw)/2:(oh-ih)/2,fps=25",
                   "-c:v", "libx264", "-profile:v", "high", "-pix_fmt", "yuv420p", "-crf", "17", "-preset", "slow",
                   "-map_metadata", "-1", "-metadata:s:v", "rotate=0", "-movflags", "+faststart", str(dst)]
        subprocess.run(cmd, check=True)
        q = probe(dst)
        if not conforms(q) or q["has_audio"]:
            errors.append(f"{label}: salida no cumple {q}")
        rows.append({
            "label": label, "signer_code": a.signer, "take": 1,
            "file": str(dst.relative_to(out)), "source_file": f"{label}/{orig.name}",
            "duration_s": round(q["duration"], 3), "fps": 25, "frames": q["frames"],
            "width": q["width"], "height": q["height"], "codec": "h264",
            "bytes": dst.stat().st_size, "sha256": sha256(dst),
            "source_sha256": sha256(orig), "source_fps": p["fps"], "process": mode,
        })
        print(f"{mode:8s} {label}")

    out.mkdir(parents=True, exist_ok=True)
    with open(out / "manifest.csv", "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader(); w.writerows(rows)
    json.dump({
        "created_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "dataset": "MSL-150 (LSM_DATA), solo el video original _001 de cada palabra",
        "signer_code": a.signer, "standard": TARGET | {"audio": False, "container": "mp4"},
        "storage_layout": "vocabulario/{label}/{signer_code}/{label}__{signer_code}__t{NN}__baseline.mp4",
        "count": len(rows), "clips": rows,
    }, open(out / "manifest.json", "w"), ensure_ascii=False, indent=1)
    print(f"\n{len(rows)} clips -> {out}")
    if errors:
        print("ERRORES:\n  " + "\n  ".join(errors)); sys.exit(1)


if __name__ == "__main__":
    main()
