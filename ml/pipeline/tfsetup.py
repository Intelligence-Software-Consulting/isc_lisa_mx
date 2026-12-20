"""Importa TensorFlow en CPU (el complemento Metal de tensorflow-macos 2.13 se cae con estas LSTM).
LISA_TF_GPU=1 para intentar la GPU."""
import os

os.environ.setdefault("TF_CPP_MIN_LOG_LEVEL", "3")


def tf():
    import tensorflow as _tf
    if os.environ.get("LISA_TF_GPU") != "1":
        try:
            _tf.config.set_visible_devices([], "GPU")
        except RuntimeError:
            pass
    return _tf
