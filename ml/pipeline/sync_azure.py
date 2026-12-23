#!/usr/bin/env python3
"""Descarga incremental (solo lectura) de los clips de signantes desde Azure Blob.

Origen:  cuenta stlisamx, contenedor lisa-contrib, prefijo vocabulario/
         vocabulario/{palabra}/{signante}/{palabra}__{signante}__tNN__{id}.csv
         (desde el 20-dic-2026 la app, y desde el 23-dic la web, suben SOLO el CSV de puntos, formato de la tesis; las tomas
         anteriores y la carga inicial S-BASE0 son .mp4 [+ .keypoints.json])
         Por cada .csv se escribe al lado {id}.meta.json con los metadatos de la tabla Clips
         (image_aspect, fps, cámara): el CSV no los lleva.
Destino: {datos}/raw/vocabulario/... (misma estructura) y {datos}/raw/sync_state.json

Reglas:
  - Solo descarga lo nuevo o lo que cambió (por ETag). Nunca escribe ni borra nada en Azure.
  - Revocaciones: si un blob ya no existe en la nube (el signante borró su clip o retiró su
    consentimiento), se borra su copia local: video, .keypoints.json y los puntos extraídos.
  - Si la tabla Clips es accesible, se omiten las tomas con estado distinto de 'accepted'
    (rejected, deleted, issued). Los clips del signante base (S-BASE0) no están en la tabla y cuentan.
  - Revisión humana local: rutas listadas en {datos}/revision/rechazados.txt no se descargan.

Autenticación: usa la sesión de `az login`. Por defecto --auth-mode key (az obtiene la llave en
el momento, no se guarda). Con el rol "Storage Blob Data Reader" asignado, use --auth-mode login.

Uso:  python ml/pipeline/sync_azure.py [--data ml/_data] [--dry-run]
"""
import argparse
import json
import os
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path

ACCOUNT, CONTAINER, PREFIX, TABLE = "stlisamx", "lisa-contrib", "vocabulario/", "Clips"
DEFAULT_DATA = Path(__file__).resolve().parents[1] / "_data"


_ENV = None


def use_account_key(account):
    """Pide la llave UNA vez (en vez de que cada llamada de az la busque, lo que es muy lento en
    paralelo) y la pasa por el entorno de los procesos hijos. No se escribe en disco."""
    global _ENV
    r = subprocess.run(["az", "storage", "account", "keys", "list", "-n", account, "--query", "[0].value", "-o", "tsv"],
                       capture_output=True, text=True)
    if r.returncode == 0 and r.stdout.strip():
        _ENV = {**os.environ, "AZURE_STORAGE_ACCOUNT": account, "AZURE_STORAGE_KEY": r.stdout.strip()}


def az(args, auth):
    cmd = ["az", *args, "--auth-mode", auth, "--only-show-errors", "-o", "json"]
    r = subprocess.run(cmd, capture_output=True, text=True, env=_ENV)
    if r.returncode:
        raise RuntimeError(r.stderr.strip()[-600:])
    return json.loads(r.stdout) if r.stdout.strip() else None


def list_blobs(account, container, prefix, auth):
    rows = az(["storage", "blob", "list", "--account-name", account, "-c", container, "--prefix", prefix,
               "--num-results", "*", "--query", "[].{name:name,etag:properties.etag,size:properties.contentLength,"
               "modified:properties.lastModified}"], auth)
    return {r["name"]: r for r in rows if r["name"].endswith((".csv", ".mp4", ".keypoints.json"))}


def clip_status(table_account, auth):
    """({ruta: estado}, {ruta del CSV: metadatos}) desde la tabla Clips, o (None, {}) si no está disponible."""
    try:
        rows = az(["storage", "entity", "query", "-t", TABLE, "--account-name", table_account,
                   "--select", "status", "videoPath", "keypointsPath", "imageWidth", "imageHeight", "camera", "fps",
                   "durationMs", "source", "device", "--num-results", "*"], auth)
    except RuntimeError as e:
        print(f"AVISO: no se pudo leer la tabla {TABLE} en {table_account} ({str(e).splitlines()[-1] if str(e) else e}); "
              "se usan solo los blobs presentes.", file=sys.stderr)
        return None, {}
    items = rows.get("items", rows) if isinstance(rows, dict) else rows
    st, meta = {}, {}
    for r in items or []:
        for k in ("videoPath", "keypointsPath"):
            if r.get(k):
                st[r[k]] = r.get("status")
        kp = r.get("keypointsPath") or ""
        if kp.endswith(".csv"):
            w, h = r.get("imageWidth") or 0, r.get("imageHeight") or 0
            meta[kp] = {"image_width": w, "image_height": h, "image_aspect": (h / w) if w and h else None,
                        "camera": r.get("camera"), "fps": r.get("fps"), "duration_ms": r.get("durationMs"),
                        "source": r.get("source"), "device": r.get("device")}
    return st, meta


def stem_of(name):
    """Ruta sin extensión: el video y sus puntos comparten la misma."""
    for ext in (".keypoints.json", ".mp4", ".csv"):
        if name.endswith(ext):
            return name[:-len(ext)]
    return name


def signer_of(name):
    parts = name.split("/")
    return parts[2] if len(parts) > 3 else ""


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--data", default=str(DEFAULT_DATA))
    ap.add_argument("--account", default=ACCOUNT)
    ap.add_argument("--container", default=CONTAINER)
    ap.add_argument("--prefix", default=PREFIX)
    ap.add_argument("--table-account", default=ACCOUNT, help="cuenta donde vive la tabla Clips de la API")
    ap.add_argument("--auth-mode", default="key", choices=["key", "login"])
    ap.add_argument("--workers", type=int, default=8)
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args()

    data = Path(a.data)
    raw = data / "raw"
    state_path = raw / "sync_state.json"
    state = json.loads(state_path.read_text()) if state_path.exists() else {"blobs": {}, "runs": []}
    rejected_file = data / "revision" / "rechazados.txt"
    rejected = {stem_of(l.strip()) for l in rejected_file.read_text().splitlines() if l.strip() and not l.startswith("#")} \
        if rejected_file.exists() else set()

    if a.auth_mode == "key":
        use_account_key(a.account)
    remote = list_blobs(a.account, a.container, a.prefix, a.auth_mode)
    status, meta = clip_status(a.table_account, a.auth_mode)

    def wanted(name):
        if stem_of(name) in rejected:
            return False
        if status is not None and signer_of(name) != "S-BASE0":
            s = status.get(name)
            if s is not None and s != "accepted":
                return False
        return True

    todo = [n for n, b in remote.items()
            if wanted(n) and (state["blobs"].get(n, {}).get("etag") != b["etag"] or not (raw / n).exists())]
    gone = [n for n in state["blobs"] if n not in remote or not wanted(n)]

    print(f"Nube: {len(remote)} archivos; nuevos/cambiados: {len(todo)}; a borrar localmente: {len(gone)}")
    if a.dry_run:
        for n in todo[:20]:
            print("  +", n)
        for n in gone[:20]:
            print("  -", n)
        return

    for n in gone:
        media = n.endswith((".mp4", ".csv"))
        for p in (raw / n, raw / (n[:-4] + ".meta.json") if n.endswith(".csv") else None,
                  data / "keypoints" / (n[:-4] + ".npy") if media else None,
                  data / "keypoints" / (n[:-4] + ".json") if media else None):
            if p is not None and p.exists():
                p.unlink()
        state["blobs"].pop(n, None)

    def download(n):
        dst = raw / n
        dst.parent.mkdir(parents=True, exist_ok=True)
        az(["storage", "blob", "download", "--account-name", a.account, "-c", a.container, "-n", n,
            "-f", str(dst), "--overwrite", "true", "--no-progress"], a.auth_mode)
        if n.endswith(".csv"):
            dst.with_suffix(".meta.json").write_text(json.dumps(meta.get(n, {}), indent=1))
        return n

    ok, failed = [], []
    with ThreadPoolExecutor(a.workers) as ex:
        futs = {ex.submit(download, n): n for n in todo}
        for f in futs:
            n = futs[f]
            try:
                f.result(); ok.append(n)
                state["blobs"][n] = {k: remote[n][k] for k in ("etag", "size", "modified")}
            except Exception as e:  # noqa: BLE001
                failed.append((n, str(e)[-200:]))

    new_signers = sorted({signer_of(n) for n in ok})
    state["runs"].append({"at": datetime.now(timezone.utc).isoformat(timespec="seconds"), "downloaded": len(ok),
                          "removed": len(gone), "failed": len(failed), "signers": new_signers,
                          "table_status": status is not None})
    raw.mkdir(parents=True, exist_ok=True)
    state_path.write_text(json.dumps(state, indent=1))
    print(f"Descargados {len(ok)}, borrados {len(gone)}, fallidos {len(failed)}. Signantes con clips nuevos: {', '.join(new_signers) or '—'}")
    for n, e in failed[:10]:
        print(f"  ERROR {n}: {e}", file=sys.stderr)
    if failed:
        sys.exit(1)


if __name__ == "__main__":
    main()
