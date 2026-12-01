"""NYX speech-to-text sidecar - local transcription for the mobile voice mode.

Why a separate service and a separate virtualenv: faster-whisper pulls in ctranslate2,
onnxruntime and its own numpy. The NYX engine venv must not be disturbed by them, so this
runs on its own interpreter and talks to the mobile gateway over loopback.

Contract:
  POST /stt   body = raw PCM, signed 16-bit little endian, mono, 16 kHz
              header X-Nyx-Token = the shared loopback token
              -> {"text": "...", "ms": 512, "seconds": 3.4, "engine": "faster-whisper/small"}
  GET  /health -> {"status":"ok","model":...,"loaded":true}

Nothing leaves this host: the audio is decoded in memory, transcribed on CPU and dropped.
Only durations are logged, never the audio nor the transcript.
"""
from __future__ import annotations
import hmac, json, os, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HOST, PORT = "127.0.0.1", 18798
MODEL_SIZE = os.environ.get("NYX_STT_MODEL", "small")
MODEL_ROOT = r"D:/BEWOLF/runtime/stt-models"
TOKEN_FILE = Path(r"D:/BEWOLF/config/nyx-mobile/stt.token")
LOG = Path(r"D:/BEWOLF/quality/nyx_stt/stt.log")
MAX_BODY = 2 * 1024 * 1024          # ~65 s de parole au format 16 kHz 16 bits
MIN_SAMPLES = 3200                  # 0,2 s
THREADS = int(os.environ.get("NYX_STT_THREADS", "6"))
# Oriente le vocabulaire vers le lexique du lab : sans cela « NYX » devient « Nix ».
PROMPT = ("Conversation avec NYX, l'agent du lab BEWOLF. Vocabulaire courant : NYX, BEWOLF, Sigma, "
          "Atlas, Orion, Jarvis, Commander, AppVision, Milestone, Proxmox, Tailscale, pve1, pve2, pve3, "
          "Pixel, passerelle, conteneur, sauvegarde.")

TOKEN = TOKEN_FILE.read_text(encoding="ascii").strip()
if len(TOKEN) < 32:
    raise RuntimeError("Jeton STT manquant ou trop court")

_model = None
_lock = threading.Lock()
_load_lock = threading.Lock()


def log(line: str) -> None:
    try:
        LOG.parent.mkdir(parents=True, exist_ok=True)
        if LOG.exists() and LOG.stat().st_size > 262144:
            LOG.replace(str(LOG) + ".1")
        with open(LOG, "a", encoding="utf-8") as f:
            f.write("%s %s\n" % (time.strftime("%Y-%m-%d %H:%M:%S"), line))
    except Exception:
        pass


def model():
    global _model
    if _model is None:
        with _load_lock:
            if _model is None:
                from faster_whisper import WhisperModel
                t0 = time.monotonic()
                _model = WhisperModel(MODEL_SIZE, device="cpu", compute_type="int8",
                                      cpu_threads=THREADS, download_root=MODEL_ROOT)
                log("modele %s charge en %.1f s" % (MODEL_SIZE, time.monotonic() - t0))
    return _model


def transcribe(pcm: bytes) -> tuple[str, float]:
    import numpy as np
    audio = np.frombuffer(pcm, dtype="<i2").astype("float32") / 32768.0
    seconds = len(audio) / 16000.0
    if len(audio) < MIN_SAMPLES:
        return "", seconds
    m = model()
    with _lock:                      # une transcription a la fois : le CPU est deja sature
        segs, _info = m.transcribe(audio, language="fr", beam_size=1, vad_filter=False,
                                   condition_on_previous_text=False, without_timestamps=True,
                                   initial_prompt=PROMPT, temperature=0.0,
                                   no_speech_threshold=0.5, log_prob_threshold=-1.0)
        text = "".join(s.text for s in segs).strip()
    # Whisper rend parfois le prompt ou une formule de remplissage sur un extrait vide.
    if text.lower().strip(" .!?") in ("", "merci", "sous-titres realises par la communaute d'amara.org",
                                      "sous-titrage societe radio-canada", "merci d'avoir regarde cette video"):
        text = ""
    return text, seconds


class Handler(BaseHTTPRequestHandler):
    server_version = "NyxStt/1.0"
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def _json(self, code: int, payload: dict):
        raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(raw)

    def _ok(self) -> bool:
        if self.client_address[0] != "127.0.0.1":
            return False
        got = (self.headers.get("X-Nyx-Token") or "").strip()
        return hmac.compare_digest(got.encode("utf-8"), TOKEN.encode("utf-8"))

    def do_GET(self):
        if self.path == "/health":
            return self._json(200, {"status": "ok", "model": MODEL_SIZE, "loaded": _model is not None})
        return self._json(404, {"error": "introuvable"})

    def do_POST(self):
        if self.path != "/stt":
            return self._json(404, {"error": "introuvable"})
        if not self._ok():
            return self._json(401, {"error": "non_autorise"})
        try:
            n = int(self.headers.get("Content-Length") or 0)
            if not 0 < n <= MAX_BODY:
                raise ValueError("taille")
            pcm = self.rfile.read(n)
        except Exception as e:
            return self._json(400, {"error": "requete_invalide", "detail": str(e)[:80]})
        t0 = time.monotonic()
        try:
            text, seconds = transcribe(pcm)
        except Exception as e:
            log("ECHEC %s" % type(e).__name__)
            return self._json(500, {"error": "transcription_impossible", "detail": type(e).__name__})
        ms = int((time.monotonic() - t0) * 1000)
        log("ok %.2fs audio -> %d ms (%d caracteres)" % (seconds, ms, len(text)))
        return self._json(200, {"text": text, "ms": ms, "seconds": round(seconds, 2),
                                "engine": "faster-whisper/" + MODEL_SIZE})


def main():
    model()                                     # charge le modele avant d'accepter du trafic
    srv = ThreadingHTTPServer((HOST, PORT), Handler)
    srv.daemon_threads = True
    print("NYX STT ready on %s:%d (%s, loopback only)" % (HOST, PORT, MODEL_SIZE), flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
