"""NYX mobile gateway V3 - tailnet-only front door for the Pixel and desktop apps.

Path:  phone (Tailscale) -> `tailscale serve` HTTPS :7443 (tailnet only, never Funnel)
       -> this gateway 127.0.0.1:18797 -> NYX bridge 127.0.0.1:18794 (agent layer).

Security model (unchanged from V1/V2):
  - Listens on loopback only. Only tailscaled (serve) reaches it from outside.
  - Identity = the Tailscale-User-Login header set by `tailscale serve`; it must be in
    allowed_logins.txt. Requests without it are refused.
  - The bridge token stays on this host. The phone never sees any secret.
  - Fixed static files only (no path traversal), bounded bodies, per-login rate limit,
    access log without message content.

V3 additions:
  - Separate rate buckets: the voice mode issues one short TTS request per sentence,
    which must not consume the chat budget.
  - gzip for text assets (the V3 shell is one 70 KiB file; this cuts it to ~17 KiB).
  - Small in-memory TTS cache so replaying an answer costs nothing.
  - /api/tools: read-only catalogue of the agent tools, for the composer tool sheet.
  - /api/whoami exposes the build so the PWA can refresh itself when it is out of date.
"""
from __future__ import annotations
import gzip, hashlib, json, threading, time, urllib.error, urllib.request, uuid
from collections import OrderedDict
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

APP_VERSION = "3.0.0"
HOST, PORT = "127.0.0.1", 18797
APP = Path(r"D:/BEWOLF/app/nyx_mobile")
STATIC = APP / "static"
BRIDGE = "http://127.0.0.1:18794/v1/chat/completions"
BRIDGE_TOKEN = Path(r"D:/BEWOLF/config/nyx-jarvis-agent/bridge.token").read_text(encoding="ascii").strip()
ALLOWED_FILE = Path(r"D:/BEWOLF/config/nyx-mobile/allowed_logins.txt")
FEEDBACK = Path(r"D:/BEWOLF/data/nyx_mobile/feedback.jsonl")
LOG = Path(r"D:/BEWOLF/quality/nyx_mobile/access.log")
TOOLS_FILE = APP / "tools.json"
MODEL = "Nyx-Qwen3.6-35B-A3B-Q5"

# Female French neural voices (edge-tts). The spoken text is sent to Microsoft's speech service.
VOICES = {"vivienne": "fr-FR-VivienneMultilingualNeural", "denise": "fr-FR-DeniseNeural"}
VOICE_ORDER = ("vivienne", "denise")
RATES = {"-8%", "+4%", "+16%"}
TTS_MAX = 1200          # one sentence group at a time; the app splits long answers
TTS_CACHE_MAX = 48
TTS_CACHE_BYTES = 8 * 1024 * 1024

MAX_BODY = 96 * 1024
MAX_MESSAGES = 12
MAX_CHARS = 8000
# One bucket per kind of work: chatting is rare and heavy, speaking is frequent and light.
BUCKETS = {"chat": (300, 40), "tts": (300, 400), "feedback": (300, 60)}
GZIP_TYPES = ("text/", "application/json", "application/manifest+json", "image/svg+xml", "text/javascript")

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
    # Metadata only: never the question nor the answer.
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
    now = time.time()
    key = (login, bucket)
    with _lock:
        hits = [t for t in _hits.get(key, []) if now - t < window]
        if len(hits) >= limit:
            _hits[key] = hits
            return False
        hits.append(now)
        _hits[key] = hits
        return True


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
        _tts_cache[key] = audio
        _tts_bytes += len(audio)
        while len(_tts_cache) > TTS_CACHE_MAX or _tts_bytes > TTS_CACHE_BYTES:
            _, old = _tts_cache.popitem(last=False)
            _tts_bytes -= len(old)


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


class Handler(BaseHTTPRequestHandler):
    server_version = "NyxMobile/3.0"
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

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n <= 0 or n > MAX_BODY:
            raise ValueError("taille de requete invalide")
        return json.loads(self.rfile.read(n).decode("utf-8"))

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
                                    "voices": list(VOICE_ORDER)})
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
        bucket = {"/api/chat": "chat", "/api/tts": "tts", "/api/feedback": "feedback"}.get(path)
        if bucket is None:
            log("POST", path, 404, login)
            return self._json(404, {"error": "introuvable"})
        if not rate_ok(login, bucket):
            log("POST", path, 429, login)
            return self._json(429, {"error": "trop_de_requetes", "detail": "Patiente quelques minutes."})
        try:
            body = self._body()
        except Exception as e:
            log("POST", path, 400, login)
            return self._json(400, {"error": "requete_invalide", "detail": str(e)[:120]})
        if bucket == "chat":
            return self._chat(login, body)
        if bucket == "feedback":
            return self._feedback(login, body)
        return self._tts(login, body)

    def do_PUT(self):
        log(self.command, self.path.split("?", 1)[0], 405)
        self._json(405, {"error": "methode_refusee"})

    do_DELETE = do_PATCH = do_PUT

    # ------------------------------------------------------------ actions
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
        payload = json.dumps({"model": MODEL, "messages": clean, "stream": False}).encode("utf-8")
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
        rid = uuid.uuid4().hex[:12]
        log("POST", "/api/chat", 200, login, "id=%s latence=%ss" % (rid, latency))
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
            ck = hashlib.sha256(("%s|%s|%s" % (voice, rate, text)).encode("utf-8")).hexdigest()
            hit = tts_cached(ck)
            if hit:
                log("POST", "/api/tts", 200, login, "cache voix=%s %sc" % (key, len(text)))
                return self._send(200, hit, "audio/mpeg")
            try:
                audio = synth(text, voice, rate)
                if audio:
                    tts_store(ck, audio)
                    log("POST", "/api/tts", 200, login,
                        "voix=%s %sc %ss" % (key, len(text), round(time.monotonic() - t0, 1)))
                    return self._send(200, audio, "audio/mpeg")
                last = "audio_vide"
            except Exception as e:
                last = type(e).__name__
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
