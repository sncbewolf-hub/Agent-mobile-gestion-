"""Tests qui passent par l'ecran du Pixel : notification locale et confirmation
d'une action sensible. Utilise le pilotage accessibilite existant.

Usage : python test_ui.py [token_a_confirmer]
"""
import json, re, sys, time
import gateway_cli as g

DEVICE = "545ecd34-7317-438a-8a80-389577664f07"
TOKEN = sys.argv[1] if len(sys.argv) > 1 else None
report = {}


def screen():
    return g.command(DEVICE, "screen", {})


def nodes():
    return screen().get("nodes", [])


def tap_node(node):
    v = list(map(int, re.findall(r"\d+", node["bounds"])))
    if v[2] <= v[0] or v[3] <= v[1]:
        raise RuntimeError("Cible sans surface : " + str(node.get("text")))
    return g.command(DEVICE, "tap", {"x": (v[0] + v[2]) // 2, "y": (v[1] + v[3]) // 2})


def texts(ns):
    return [n.get("text") for n in ns if n.get("text") not in ("null", None, "")]


def seek(match, label, scrolls=6):
    """Cherche un controle, en faisant defiler l'ecran si besoin."""
    for attempt in range(scrolls + 1):
        ns = nodes()
        found = next((n for n in ns if match(n)), None)
        if found:
            return found
        if attempt < scrolls:
            g.command(DEVICE, "swipe", {"x": 540, "y": 1900, "x2": 540, "y2": 800, "duration": 350})
            time.sleep(.6)
    print("ECRAN", texts(nodes())[:25], flush=True)
    raise RuntimeError("Controle introuvable : " + label)


def watch_status():
    return g.command(DEVICE, "network", {"watch": "status"})["agent"]["status"]


print("--- ouverture de l'application locale ---", flush=True)
g.command(DEVICE, "home", {})
time.sleep(.8)
launcher = next((n for n in nodes() if n.get("text") == "Pilotage Pixel A"), None)
if launcher is None:
    g.command(DEVICE, "swipe", {"x": 540, "y": 2000, "x2": 540, "y2": 700, "duration": 400})
    time.sleep(1.0)
    launcher = seek(lambda n: n.get("text") == "Pilotage Pixel A", "icone Pilotage Pixel A", scrolls=2)
tap_node(launcher)
time.sleep(1.2)
report["ecran_application"] = texts(nodes())[:6]

print("--- ouverture de l'ecran Veille ---", flush=True)
tap_node(seek(lambda n: (n.get("text") or "").startswith("VEILLE"), "bouton VEILLE", scrolls=3))
time.sleep(1.2)
veille = texts(nodes())
report["ecran_veille"] = veille[:10]

before = watch_status()
report["avant"] = {k: before[k] for k in ("local_events", "by_kind", "recorded_total")}

print("--- T4 notification locale de test ---", flush=True)
tap_node(seek(lambda n: "Tester la r" in (n.get("text") or ""), "bouton de test"))
time.sleep(4)
after = watch_status()
report["apres_test"] = {k: after[k] for k in ("local_events", "by_kind", "recorded_total")}
avant_test = before["by_kind"].get("test_notification", {}).get("count", 0)
apres_test = after["by_kind"].get("test_notification", {}).get("count", 0)
report["T4_notification_detectee"] = apres_test > avant_test
print("T4", avant_test, "->", apres_test, flush=True)

if TOKEN:
    print("--- T5 confirmation sur le telephone ---", flush=True)
    pending = g.command(DEVICE, "network", {"watch": "pending"})["agent"]["pending"]
    report["T5_avant_confirmation"] = pending
    tap_node(seek(lambda n: n.get("text") == "Autoriser", "bouton Autoriser"))
    time.sleep(2.5)
    ns = nodes()
    packages = {n.get("package") for n in ns}
    report["T5_packages_apres"] = sorted(p for p in packages if p)
    report["T5_horloge_ouverte"] = "com.google.android.deskclock" in packages
    report["T5_apres_confirmation"] = g.command(
        DEVICE, "network", {"watch": "pending"})["agent"]["pending"]
    report["T5_audit"] = g.command(DEVICE, "network", {"watch": "audit", "limit": 6})["agent"]["audit"]
    print("T5 horloge ouverte :", report["T5_horloge_ouverte"], flush=True)

g.command(DEVICE, "home", {})
print(json.dumps(report, ensure_ascii=False, indent=1), flush=True)
