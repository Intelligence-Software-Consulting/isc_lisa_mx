import numpy as np, json, time, os, itertools
os.environ["TF_CPP_MIN_LOG_LEVEL"] = "3"
import tensorflow as tf

U = "/mnt/user-data/uploads/PhD"
MODELS = {
    "v46_LSTM_128_128": f"{U}/LSM_DATA_04_MODEL_VERSIONS/v46/LSTM_128_128/LSTM_128_128.h5",
    "v46_LSTM_64_128": f"{U}/LSM_DATA_04_MODEL_VERSIONS/v46/LSTM_64_128/LSTM_64_128.h5",
    "v45_LSTM_64_128_ref": f"{U}/MSL-150/models/trained_models/LSTM_64_128/LSTM_64_128.h5",
}
labels = [l["id"].upper() for l in json.load(open("/mnt/project-files/lisa-mx/contracts/labels.v1.json"))["labels"]]
STORIES = {
    0: ["AYER", "LUNES", "YO", "BEBER", "FRIO", "HOY", "YO", "CANSADO"],
    1: ["HOY", "PERRO", "YO", "PELEAR", "YO", "BRAZO", "DOLOR", "AMBULANCIA", "RAPIDO"],
    2: ["AHORA", "YO", "MAL", "MAREO", "DOLOR", "HOSPITAL", "IR", "DOCTOR"],
    3: ["HOY", "CAMARON", "COMER", "YO", "MAL", "EMERGENCIA"],
    4: ["HOY", "ESPOSA", "CONVULSIONES", "AMBULANCIA", "RAPIDO"],
    5: ["HOY", "TRABAJO", "YO", "MANO", "INFECCION", "DOCTOR", "VER", "RAPIDO"],
}
FPS, INTERVAL, STRIDE, THR_LOG = 30, 60, 2, 0.5


def windows(kps, order, admission):
    """Yield (frame_count, window) exactly when the notebook would run the model."""
    seq = []
    for fc, k in enumerate(kps, start=1):
        has_hand = k[100:].any() and k[:100].any()
        if not admission or has_hand:
            if order == "newest_first":
                seq.insert(0, k); seq = seq[:30]
            else:
                seq.append(k); seq = seq[-30:]
        if fc % STRIDE == 0 and len(seq) == 30:
            yield fc, np.array(seq, dtype=np.float32)


def score_case(probs_by_frame, n_frames, story):
    intervals = {}
    glob = []
    for fc, p in probs_by_frame:
        i = int(np.argmax(p))
        if p[i] > THR_LOG:
            ii = (fc - 1) // INTERVAL
            intervals.setdefault(ii, set()).add(labels[i]); glob.append(labels[i])
    sr = [1 if w in intervals.get(k, set()) else 0 for k, w in enumerate(story)]
    kd = [1 if w in glob else 0 for w in story]
    return sr, kd


res = {}
for mname, path in MODELS.items():
    model = tf.keras.models.load_model(path, compile=False)
    for extract, order, adm in itertools.product(["resize800x500", "native"], ["newest_first", "oldest_first"], [False, True]):
        tot_sr = tot_kd = tot_n = 0; per = {}
        for c in range(6):
            kps = np.load(f"kp_{extract}_{c}.npy")
            ws = list(windows(kps, order, adm))
            if ws:
                P = model.predict(np.stack([w for _, w in ws]), batch_size=256, verbose=0)
                pbf = list(zip([f for f, _ in ws], P))
            else:
                pbf = []
            sr, kd = score_case(pbf, len(kps), STORIES[c])
            per[c] = round(100 * sum(sr) / len(sr), 1)
            tot_sr += sum(sr); tot_kd += sum(kd); tot_n += len(sr)
        key = f"{mname}|{extract}|{order}|adm={adm}"
        res[key] = {"SR": round(100 * tot_sr / tot_n, 2), "KD": round(100 * tot_kd / tot_n, 2), "per_case_SR": per}
        print(key, res[key], flush=True)
    # latency of a single window on CPU
    x = np.random.rand(1, 30, 226).astype(np.float32)
    f = tf.function(lambda t: model(t, training=False)); f(x)
    t0 = time.perf_counter()
    for _ in range(200): f(x)
    res[f"{mname}|latency_ms"] = round((time.perf_counter() - t0) / 200 * 1000, 2)
    res[f"{mname}|params"] = int(model.count_params())
    print(mname, res[f"{mname}|latency_ms"], "ms", res[f"{mname}|params"], "params", flush=True)
json.dump(res, open("replay_results.json", "w"), indent=1)
