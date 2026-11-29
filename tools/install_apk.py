"""Installation d'un APK sur le Pixel par le pilotage existant.

Pas d'ADB : le telephone telecharge l'APK par son navigateur et le pilotage
accessibilite appuie sur les boutons du telechargement puis de l'installateur
Android. L'ecran doit etre deverrouille et le pilotage actif.

Usage : python install_apk.py <url> <version_attendue>
"""
import re, sys, time
import gateway_cli as g

DEVICE = "545ecd34-7317-438a-8a80-389577664f07"
URL = sys.argv[1]
EXPECTED = sys.argv[2]
APK_NAME = URL.rsplit("/", 1)[-1]

CHROME_LABELS = ("Enregistrer", "Telecharger quand meme", "Télécharger quand même",
                 "Ouvrir", APK_NAME)
SYSTEM_LABELS = ("Programme installation kit", "Une seule fois", "Continuer")
INSTALLER_LABELS = ("Mettre à jour", "Mettre a jour", "Installer", "Ouvrir", "OK")


def nodes():
    return g.command(DEVICE, "screen", {}).get("nodes", [])


def tap(node):
    v = list(map(int, re.findall(r"\d+", node["bounds"])))
    if v[2] <= v[0] or v[3] <= v[1]:
        raise RuntimeError("Cible sans surface")
    return g.command(DEVICE, "tap", {"x": (v[0] + v[2]) // 2, "y": (v[1] + v[3]) // 2})


def show(ns):
    print("ECRAN", [(n.get("package"), n.get("text"), n.get("bounds")) for n in ns
                    if n.get("package") in ("android", "com.google.android.packageinstaller",
                                            "com.android.chrome", "corp.bewolf.atlasmobile")
                    and n.get("text") not in ("null", None, "")][:14], flush=True)


def find(pred, tries=5):
    ns = []
    for _ in range(tries):
        ns = nodes()
        target = next((n for n in ns if pred(n)), None)
        if target is not None:
            return target
        time.sleep(.3)
    show(ns)
    raise RuntimeError("Controle attendu non visible")


def version():
    state = g.api("status", {})
    entry = next((d for d in state.get("devices", []) if d.get("device") == DEVICE), {})
    return entry.get("capabilities", {}).get("app_version")


print("VERSION_AVANT", version(), flush=True)
print("HOME", g.command(DEVICE, "home", {}), flush=True)
time.sleep(.5)
tap(find(lambda n: n.get("text") == "Chrome"
         and n.get("package") == "com.google.android.apps.nexuslauncher"))
time.sleep(.8)
print("BARRE_ADRESSE", g.command(DEVICE, "tap", {"x": 416, "y": 225}), flush=True)
time.sleep(.4)
if not g.command(DEVICE, "text", {"text": URL}).get("ok"):
    raise RuntimeError("Champ d'adresse indisponible")
tap(find(lambda n: n.get("id") == "com.android.chrome:id/line_1" and n.get("text") == URL))

deadline = time.monotonic() + 110
last = None
while time.monotonic() < deadline:
    current = version()
    if current == EXPECTED:
        print("VERSION_INSTALLEE", current, flush=True)
        break
    try:
        ns = nodes()
    except RuntimeError as error:
        # L'application est remplacee : la session de pilotage repart d'elle-meme.
        if "Session" in str(error) or "arr" in str(error):
            time.sleep(1.5)
            continue
        raise
    actionable = None
    for n in ns:
        package, text, rid = n.get("package"), n.get("text", ""), n.get("id", "")
        if package == "com.android.chrome" and (
                text in CHROME_LABELS
                or (rid == "com.android.chrome:id/message_primary_button" and text == "Ouvrir")):
            actionable = n
            break
        if package == "android" and text in SYSTEM_LABELS:
            actionable = n
            break
        if package in ("com.google.android.packageinstaller",
                       "com.android.packageinstaller") and text in INSTALLER_LABELS:
            actionable = n
            break
    if actionable:
        print("ACTION", actionable.get("package"), actionable.get("text"),
              tap(actionable), flush=True)
        time.sleep(.9)
    else:
        snapshot = str(ns)
        if snapshot != last:
            show(ns)
            last = snapshot
        time.sleep(1.2)
else:
    print("INSTALLATION_NON_CONFIRMEE", version(), flush=True)
    raise SystemExit(1)

g.command(DEVICE, "home", {})
print("TERMINE", version(), flush=True)
