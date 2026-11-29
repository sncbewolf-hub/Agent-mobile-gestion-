"""Serveur de mise a jour temporaire pour un APK.

Sert l'APK sur 127.0.0.1:18905, derriere le front Tailscale deja en place. Le lien
contient un jeton aleatoire, expire au bout de 30 minutes et n'accepte que trois
telechargements. Aucune autre route n'est exposee.

Usage : python serve_apk.py <chemin_apk> <nom_telecharge> <fichier_url_de_sortie>
"""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import secrets, sys, time

APK = Path(sys.argv[1])
NAME = sys.argv[2]
OUT = Path(sys.argv[3])
BASE = "https://desktop-bewolf.tailc4a658.ts.net:10000/atlas-update"
TOKEN = secrets.token_urlsafe(20)
LINK = "/d/" + TOKEN + "/" + NAME
OUT.write_text(BASE + LINK, encoding="utf-8")
started = time.monotonic()
count = 0


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        global count
        if self.path not in (LINK, "/atlas-update" + LINK) or time.monotonic() - started > 1800 or count >= 3:
            self.send_error(404)
            return
        data = APK.read_bytes()
        count += 1
        self.send_response(200)
        self.send_header("Content-Type", "application/vnd.android.package-archive")
        self.send_header("Content-Disposition", 'attachment; filename="%s"' % NAME)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)
        print("APK_DELIVERED", len(data), count, flush=True)

    def log_message(self, fmt, *args):
        pass


print("DOWNLOAD_READY", APK.exists(), APK.stat().st_size, flush=True)
ThreadingHTTPServer(("127.0.0.1", 18905), Handler).serve_forever()
