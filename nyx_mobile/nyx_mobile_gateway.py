"""NYX mobile gateway V3.1 - tailnet-only front door for the Pixel and desktop apps.

Path:  phone (Tailscale) -> `tailscale serve` HTTPS :7443 (tailnet only, never Funnel)
       -> this gateway 127.0.0.1:18797 -> NYX bridge 127.0.0.1:18794 (agent layer)
                                       -> NYX STT  127.0.0.1:18798 (local transcription)

Security model (unchanged since V1):
  - Listens on loopback only. Only tailscaled (serve) reaches it from outside.
  - Identity = the Tailscale-User-Login header set by `tailscale serve`; it must be in
    allowed_logins.txt. Requests without it are refused.
  - The bridge token and the STT token stay on this host. The phone never sees any secret.
  - Fixed static files only (no path traversal), bounded bodies, per-login rate limit,
    access log without message content.

V3.1:
  - /api/stt : raw 16 kHz PCM in, text out. The audio is transcribed on this PC by
    faster-whisper and never leaves the tailnet. Nothing is written to disk.
  - /api/voicelog : timings of a voice exchange (numbers only, no transcript) so the
    real latency on the Pixel can be read back here.
  - /api/chat accepts mode="voice": the answer is kept short for speech, and the first
    sentences are synthesised straight away so the phone's first /api/tts hits the cache.
"""
from __future__ import annotations
import gzip, hashlib, json, threading, time, urllib.error, urllib.request, uuid
from collections import OrderedDict
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

APP_VERSION = "3.1.0"
HOST, PORT = "127.0.0.1", 18797
APP = Path(r"D:/BEWOLF/app/nyx_mobile")
STATIC = APP / "static"
BRIDGE = "http://127.0.0.1:18794/v1/chat/completions"
BRIDGE_TOKEN = Path(r"D:/BEWOLF/config/nyx-jarvis-agent/bridge.token").read_text(encoding="ascii").strip()
STT_URL = "http://127.0.0.1:18798/stt"
STT_HEALTH = "http://127.0.0.1:18798/health"
STT_TOKEN_FILE = Path(r"D:/BEWOLF/config/nyx-mobile/stt.token")
ALLOWED_FILE = Path(r"D:/BEWOLF/config/nyx-mobile/allowed_logins.txt")
FEEDBACK = Path(r"D:/BEWOLF/data/nyx_mobile/feedback.jsonl")
VOICELOG = Path(r"D:/BEWOLF/quality/nyx_mobile/voice_metrics.jsonl")
LOG = Path(r"D:/BEWOLF/quality/nyx_mobile/access.log")
TOOLS_FILE = APP / "tools.json"
MODEL = "Nyx-Qwen3.6-35B-A3B-Q5"

try:
    STT_TOKEN = STT_TOKEN_FILE.read_text(encoding="ascii").strip()
except OSError:
    STT_TOKEN = ""

# Female French neural voices (edge-tts). The spoken text is sent to Microsoft's speech service.
VOICES = {"vivienne": "fr-FR-VivienneMultilingualNeural", "denise": "fr-FR-DeniseNeural"}
VOICE_ORDER = ("vivienne", "denise")
RATES = {"-8%", "+4%", "+16%"}
TTS_MAX = 1200
TTS_CACHE_MAX = 64
TTS_CACHE_BYTES = 12 * 1024 * 1024

MAX_BODY = 96 * 1024
MAX_AUDIO = 2 * 1024 * 1024
MAX_MESSAGES = 12
MAX_CHARS = 8000
BUCKETS = {"chat": (300, 40), "tts": (300, 400), "stt": (300, 300),
           "feedback": (300, 60), "voicelog": (300, 200)}
GZIP_TYPES = ("text/", "application/json", "application/manifest+json", "image/svg+xml", "text/javascript")
# Consigne ajoutee en mode vocal : une reponse lue a voix haute doit etre courte.
# Elle part en message systeme, jamais collee a la question : le routage du pont lit le
# dernier message utilisateur, et une consigne glissee dedans fausserait sa decision.
BRIEF = ("Cette reponse sera lue a voix haute : deux ou trois phrases au plus, sans liste, "
         "sans tableau et sans bloc de code. Va droit au fait.")

FILES = {
    "/": ("index.html", "text/html; charset=utf-8"),
    "/index.html": ("index.html", "text/html; charset=utf-8"),
    "/manifest.json": ("manifest.json", "application/manifest+json"),
    "/sw.js": ("sw.js", "text/javascript; charset=utf-8"),
    "/icon.svg": ("icon.svg", "image/svg+xml"),
    "/icon-192.png": ("icon-192.png", "image/png"),
    "/icon-512.png": ("icon-512.png", "image/png"),
}

_lock = threading.Lock()
_hits: dict[tuple[str, str], list[float]] = {}
_tts_cache: "OrderedDict[str, bytes]" = OrderedDict()
_tts_bytes = 0
_warm = ThreadPoolExecutor(max_workers=2)
_stt_state = {"ok": False, "at": 0.0}


def allowed_logins() -> set[str]:
    try:
        return {l.strip().lower() for l in ALLOWED_FILE.read_text(encoding="utf-8").splitlines()
                if l.strip() and not l.strip().startswith("#")}
    except OSError:
        return set()


def tool_catalog() -> list[dict]:
    try:
        data = json.loads(TOOLS_FILE.read_text(encoding="utf-8"))
        out = []
        for t in data.get("tools", [])[:40]:
            if isinstance(t, dict) and isinstance(t.get("name"), str):
                out.append({"name": t["name"][:48], "desc": str(t.get("desc", ""))[:160],
                            "prompt": str(t.get("prompt", ""))[:240]})
        return out
    except Exception:
        return []


def log(method: str, path: str, code: int, login: str = "-", extra: str = "") -> None:
    # Metadata only: never the question, the answer, the audio nor the transcript.
    try:
        LOG.parent.mkdir(parents=True, exist_ok=True)
        if LOG.exists() and LOG.stat().st_size > 262144:
            LOG.replace(str(LOG) + ".1")
        with open(LOG, "a", encoding="utf-8") as f:
            f.write("%s %s %s %s %s %s\n" % (time.strftime("%Y-%m-%d %H:%M:%S"), method, path, code, login, extra))
    except Exception:
        pass


def rate_ok(login: str, bucket: str) -> bool:
    window, limit = BUCKETS.get(bucket, (300, 40))
    t = time.time()
    key = (login, bucket)
    with _lock:
        hits = [x for x in _hits.get(key, []) if t - x < window]
        if len(hits) >= limit:
            _hits[key] = hits
            return False
        hits.append(t)
        _hits[key] = hits
        return True


def stt_alive() -> bool:
    if not STT_TOKEN:
        return False
    t = time.time()
    if t - _stt_state["at"] < 20:
        return _stt_state["ok"]
    ok = False
    try:
        with urllib.request.urlopen(urllib.request.Request(STT_HEALTH), timeout=2) as r:
            ok = r.status == 200
    except Exception:
        ok = False
    _stt_state["ok"], _stt_state["at"] = ok, t
    return ok


def tts_cached(key: str):
    with _lock:
        a = _tts_cache.get(key)
        if a is not None:
            _tts_cache.move_to_end(key)
        return a


def tts_store(key: str, audio: bytes) -> None:
    global _tts_bytes
    if len(audio) > 2 * 1024 * 1024:
        return
    with _lock:
        if key in _tts_cache:
            _tts_bytes -= len(_tts_cache.pop(key))
        _tts_cache[key] = audio
        _tts_bytes += len(audio)
        while len(_tts_cache) > TTS_CACHE_MAX or _tts_bytes > TTS_CACHE_BYTES:
            _, old = _tts_cache.popitem(last=False)
            _tts_bytes -= len(old)


def cache_key(voice: str, rate: str, text: str) -> str:
    return hashlib.sha256(("%s|%s|%s" % (voice, rate, text)).encode("utf-8")).hexdigest()


def synth(text: str, voice: str, rate: str) -> bytes:
    import asyncio, edge_tts

    async def run():
        buf = bytearray()
        async for ch in edge_tts.Communicate(text, voice, rate=rate).stream():
            if ch.get("type") == "audio":
                buf += ch["data"]
        return bytes(buf)

    async def bounded():
        return await asyncio.wait_for(run(), 45)

    return asyncio.run(bounded())


def speakable(t: str) -> str:
    import re
    s = re.sub(r"```[\s\S]*?```", " Le code est affiche a l'ecran. ", t or "")
    s = re.sub(r"`([^`]+)`", r"\1", s)
    s = re.sub(r"https?://\S+", " lien affiche a l'ecran ", s)
    s = re.sub(r"^\s*#{1,6}\s+", "", s, flags=re.M)
    s = s.replace("**", "").replace("__", "")
    s = re.sub(r"^\s*[-*+]\s+", "", s, flags=re.M)
    s = re.sub(r"[|>#*_]", " ", s)
    return re.sub(r"\s+", " ", s).strip()


def first_sentences(text: str, n: int = 2) -> list[str]:
    import re
    s = speakable(text)
    if not s:
        return []
    out, buf = [], ""
    for part in re.split(r"(?<=[.!?\u2026:;])\s+", s):
        if not part:
            continue
        if buf and len(buf) + 1 + len(part) > 170:
            out.append(buf)
            buf = part
        else:
            buf = (buf + " " + part) if buf else part
        while len(buf) > 240:
            out.append(buf[:240])
            buf = buf[240:]
        if len(out) >= n:
            break
    if buf and len(out) < n:
        out.append(buf)
    return out[:n]


_inflight: dict = {}


def tts_make(text: str, voice: str, rate: str):
    """Rend l'audio de cette phrase, en ne la synthetisant qu'une seule fois.

    Le prechauffage lance par /api/chat et la demande du telephone portent sur le meme
    texte. Sans registre, les deux synthetisent en parallele et le telephone attend pour
    rien. Ici le second demandeur attend le premier, puis sert le cache.
    """
    ck = cache_key(voice, rate, text)
    hit = tts_cached(ck)
    if hit:
        return hit, "cache"
    with _lock:
        ev = _inflight.get(ck)
        mine = ev is None
        if mine:
            ev = threading.Event()
            _inflight[ck] = ev
    if not mine:
        ev.wait(45)
        return tts_cached(ck), "attente"
    try:
        audio = synth(text, voice, rate)
        if audio:
            tts_store(ck, audio)
        return audio, "synthese"
    finally:
        with _lock:
            _inflight.pop(ck, None)
        ev.set()


def prewarm(text: str, voice_key: str, rate: str) -> None:
    """Synthetise le debut de la reponse pendant que le telephone la recoit encore."""
    voice = VOICES.get(voice_key, VOICES[VOICE_ORDER[0]])
    if rate not in RATES:
        rate = "+4%"
    for chunk in first_sentences(text, 2):
        try:
            tts_make(chunk, voice, rate)
        except Exception:
            return

class Handler(BaseHTTPRequestHandler):
    server_version = "NyxMobile/3.1"
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    # ------------------------------------------------------------ helpers
    def _send(self, code: int, body: bytes, ctype: str, extra_headers=None):
        headers = dict(extra_headers or {})
        if len(body) > 700 and any(ctype.startswith(p) for p in GZIP_TYPES) \
           and "gzip" in (self.headers.get("Accept-Encoding") or ""):
            body = gzip.compress(body, 6)
            headers["Content-Encoding"] = "gzip"
            headers["Vary"] = "Accept-Encoding"
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        for k, v in headers.items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body)

    def _json(self, code: int, payload: dict):
        self._send(code, json.dumps(payload, ensure_ascii=False).encode("utf-8"), "application/json; charset=utf-8")

    def _identity(self) -> str | None:
        if self.client_address[0] != "127.0.0.1":
            return None
        login = (self.headers.get("Tailscale-User-Login") or "").strip().lower()
        return login if login and login in allowed_logins() else None

    def _raw(self, limit: int) -> bytes:
        n = int(self.headers.get("Content-Length") or 0)
        if n <= 0 or n > limit:
            raise ValueError("taille de requete invalide")
        return self.rfile.read(n)

    def _body(self):
        return json.loads(self._raw(MAX_BODY).decode("utf-8"))

    # ------------------------------------------------------------ routes
    def do_GET(self):
        path = self.path.split("?", 1)[0]
        login = self._identity()
        if not login:
            log("GET", path, 401)
            return self._json(401, {"error": "non_autorise", "detail": "Acces reserve aux appareils Tailscale autorises."})
        if path == "/api/whoami":
            log("GET", path, 200, login)
            return self._json(200, {"login": login, "model": MODEL, "version": APP_VERSION,
                                    "voices": list(VOICE_ORDER), "stt": stt_alive()})
        if path == "/api/tools":
            log("GET", path, 200, login)
            return self._json(200, {"tools": tool_catalog()})
        if path in FILES:
            name, ctype = FILES[path]
            try:
                data = (STATIC / name).read_bytes()
            except OSError:
                log("GET", path, 404, login)
                return self._json(404, {"error": "introuvable"})
            log("GET", path, 200, login)
            extra = {"Service-Worker-Allowed": "/"} if name == "sw.js" else None
            return self._send(200, data, ctype, extra)
        log("GET", path, 404, login)
        return self._json(404, {"error": "introuvable"})

    def do_POST(self):
        path = self.path.split("?", 1)[0]
        login = self._identity()
        if not login:
            log("POST", path, 401)
            return self._json(401, {"error": "non_autorise"})
        bucket = {"/api/chat": "chat", "/api/tts": "tts", "/api/stt": "stt",
                  "/api/feedback": "feedback", "/api/voicelog": "voicelog"}.get(path)
        if bucket is None:
            log("POST", path, 404, login)
            return self._json(404, {"error": "introuvable"})
        if not rate_ok(login, bucket):
            log("POST", path, 429, login)
            return self._json(429, {"error": "trop_de_requetes", "detail": "Patiente quelques minutes."})
        if bucket == "stt":
            return self._stt(login)
        try:
            body = self._body()
        except Exception as e:
            log("POST", path, 400, login)
            return self._json(400, {"error": "requete_invalide", "detail": str(e)[:120]})
        if bucket == "chat":
            return self._chat(login, body)
        if bucket == "feedback":
            return self._feedback(login, body)
        if bucket == "voicelog":
            return self._voicelog(login, body)
        return self._tts(login, body)

    def do_PUT(self):
        log(self.command, self.path.split("?", 1)[0], 405)
        self._json(405, {"error": "methode_refusee"})

    do_DELETE = do_PATCH = do_PUT

    # ------------------------------------------------------------ actions
    def _stt(self, login: str):
        if not STT_TOKEN:
            log("POST", "/api/stt", 503, login, "pas_de_jeton")
            return self._json(503, {"error": "stt_indisponible", "detail": "Transcription locale non configuree."})
        try:
            pcm = self._raw(MAX_AUDIO)
        except Exception as e:
            log("POST", "/api/stt", 400, login)
            return self._json(400, {"error": "audio_invalide", "detail": str(e)[:80]})
        seconds = len(pcm) / 32000.0
        req = urllib.request.Request(STT_URL, data=pcm, method="POST", headers={
            "Content-Type": "application/octet-stream", "X-Nyx-Token": STT_TOKEN})
        t0 = time.monotonic()
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                data = json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            log("POST", "/api/stt", 502, login, "stt=%s" % e.code)
            return self._json(502, {"error": "stt_erreur", "detail": "Le service de transcription a repondu %s." % e.code})
        except Exception as e:
            _stt_state["ok"], _stt_state["at"] = False, time.time()
            log("POST", "/api/stt", 504, login, type(e).__name__)
            return self._json(504, {"error": "stt_injoignable",
                                    "detail": "Service de transcription local injoignable (%s)." % type(e).__name__})
        ms = int((time.monotonic() - t0) * 1000)
        text = str(data.get("text", ""))
        # Longueur seulement : le contenu de la parole ne va jamais dans le journal.
        log("POST", "/api/stt", 200, login, "audio=%.2fs ms=%d car=%d" % (seconds, ms, len(text)))
        return self._json(200, {"text": text, "ms": ms, "seconds": round(seconds, 2),
                                "engine": data.get("engine", "local")})

    def _voicelog(self, login: str, body: dict):
        ex = body.get("exchange") or {}
        rec = {"at": time.strftime("%Y-%m-%dT%H:%M:%S"), "login": login,
               "build": str(body.get("build", ""))[:16]}
        for k in ("sec", "stt", "sttServer", "chat", "tts", "total", "chars", "ok"):
            v = ex.get(k)
            if isinstance(v, (int, float, bool)) or v is None:
                rec[k] = v
        try:
            VOICELOG.parent.mkdir(parents=True, exist_ok=True)
            with _lock, open(VOICELOG, "a", encoding="utf-8") as f:
                f.write(json.dumps(rec, ensure_ascii=False) + "\n")
        except Exception:
            pass
        log("POST", "/api/voicelog", 200, login, "stt=%s chat=%s tts=%s" % (rec.get("stt"), rec.get("chat"), rec.get("tts")))
        return self._json(200, {"ok": True})

    def _chat(self, login: str, body: dict):
        msgs = body.get("messages")
        if not isinstance(msgs, list) or not msgs:
            log("POST", "/api/chat", 400, login)
            return self._json(400, {"error": "messages_requis"})
        clean = []
        for m in msgs[-MAX_MESSAGES:]:
            if not isinstance(m, dict) or m.get("role") not in ("user", "assistant"):
                continue
            c = m.get("content")
            if isinstance(c, str) and c.strip():
                clean.append({"role": m["role"], "content": c[:MAX_CHARS]})
        if not clean or clean[-1]["role"] != "user":
            log("POST", "/api/chat", 400, login)
            return self._json(400, {"error": "dernier_message_utilisateur_requis"})
        voice_mode = body.get("mode") == "voice"
        out = list(clean)
        if voice_mode and body.get("brief"):
            out.insert(0, {"role": "system", "content": BRIEF})
        payload = json.dumps({"model": MODEL, "messages": out, "stream": False}).encode("utf-8")
        req = urllib.request.Request(BRIDGE, data=payload, method="POST", headers={
            "Authorization": "Bearer " + BRIDGE_TOKEN, "Content-Type": "application/json"})
        t0 = time.monotonic()
        try:
            with urllib.request.urlopen(req, timeout=300) as r:
                data = json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            log("POST", "/api/chat", 502, login, "bridge=%s" % e.code)
            detail = "NYX traite deja une demande." if e.code == 429 else "Le pont NYX a repondu %s." % e.code
            return self._json(502, {"error": "nyx_indisponible", "detail": detail})
        except Exception as e:
            log("POST", "/api/chat", 504, login, type(e).__name__)
            return self._json(504, {"error": "nyx_injoignable", "detail": type(e).__name__})
        latency = round(time.monotonic() - t0, 1)
        try:
            content = data["choices"][0]["message"]["content"] or ""
        except (KeyError, IndexError, TypeError):
            log("POST", "/api/chat", 502, login, "format")
            return self._json(502, {"error": "reponse_inattendue"})
        pw = body.get("prewarm")
        if content and isinstance(pw, dict):
            # La voix des premieres phrases est fabriquee ici pendant que le telephone
            # recoit encore la reponse : son premier /api/tts tombe alors dans le cache.
            _warm.submit(prewarm, content, str(pw.get("voice", "vivienne")), str(pw.get("rate", "+4%")))
        rid = uuid.uuid4().hex[:12]
        log("POST", "/api/chat", 200, login,
            "id=%s latence=%ss mode=%s car=%d" % (rid, latency, "voix" if voice_mode else "texte", len(content)))
        return self._json(200, {"id": rid, "content": content, "latency_s": latency, "usage": data.get("usage")})

    def _feedback(self, login: str, body: dict):
        rating = body.get("rating")
        if rating not in ("up", "down"):
            log("POST", "/api/feedback", 400, login)
            return self._json(400, {"error": "rating_invalide"})
        rec = {
            "at": time.strftime("%Y-%m-%dT%H:%M:%S"),
            "login": login,
            "id": str(body.get("id", ""))[:24],
            "rating": rating,
            "question": str(body.get("question", ""))[:4000],
            "answer": str(body.get("answer", ""))[:8000],
            "correction": str(body.get("correction", ""))[:4000],
            "validated": False,  # an example becomes training material only after Sigma's review
        }
        FEEDBACK.parent.mkdir(parents=True, exist_ok=True)
        with _lock, open(FEEDBACK, "a", encoding="utf-8") as f:
            f.write(json.dumps(rec, ensure_ascii=False) + "\n")
        log("POST", "/api/feedback", 200, login, "rating=%s" % rating)
        return self._json(200, {"ok": True})

    def _tts(self, login: str, body: dict):
        text = body.get("text")
        if not isinstance(text, str) or not text.strip():
            log("POST", "/api/tts", 400, login)
            return self._json(400, {"error": "texte_requis"})
        text = text.strip()[:TTS_MAX]
        want = str(body.get("voice") or VOICE_ORDER[0]).lower()
        rate = str(body.get("rate") or "+4%")
        if rate not in RATES:
            rate = "+4%"
        order = [want] + [v for v in VOICE_ORDER if v != want] if want in VOICES else list(VOICE_ORDER)
        t0, last = time.monotonic(), "-"
        for key in order:
            voice = VOICES[key]
            try:
                audio, how = tts_make(text, voice, rate)
            except Exception as e:
                last = type(e).__name__
                continue
            if audio:
                log("POST", "/api/tts", 200, login,
                    "%s voix=%s %sc %ss" % (how, key, len(text), round(time.monotonic() - t0, 2)))
                return self._send(200, audio, "audio/mpeg")
            last = "audio_vide"
        log("POST", "/api/tts", 502, login, last)
        return self._json(502, {"error": "synthese_indisponible", "detail": last})

def main():
    srv = ThreadingHTTPServer((HOST, PORT), Handler)
    srv.daemon_threads = True
    print("NYX mobile gateway %s ready on %s:%d (loopback, tailnet via tailscale serve)"
          % (APP_VERSION, HOST, PORT), flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
