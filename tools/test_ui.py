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


def dismiss_capture():
    """L'ecran principal relance la demande de partage video : elle est refusee ici,
    le test de veille n'a pas besoin de la capture d'ecran."""
    for _ in range(3):
        ns = nodes()
        share = next((n for n in ns if (n.get("text") or "").startswith("Partager votre")), None)
        if share is None:
            return False
        cancel = next((n for n in ns if n.get("text") == "Annuler"), None)
        if cancel is None:
            return False
        tap_node(cancel)
        time.sleep(1.0)
    return True


print("--- refus de la demande de partage d'ecran si presente ---", flush=True)
report["partage_ecran_refuse"] = dismiss_capture()
g.command(DEVICE, "home", {})
time.sleep(.8)

print("--- ouverture du volet de notifications ---", flush=True)
g.command(DEVICE, "swipe", {"x": 540, "y": 8, "x2": 540, "y2": 1400, "duration": 450})
time.sleep(1.5)
shade = texts(nodes())
report["volet_notifications"] = shade[:18]

print("--- ouverture de l'ecran Veille par la notification de l'agent ---", flush=True)
demand = next((n for n in nodes() if "autorisation demandee" in (n.get("text") or "")), None)
if demand is None:
    demand = next((n for n in nodes() if "Agent" in (n.get("text") or "")), None)
report["notification_agent_visible"] = demand is not None
if demand is None:
    raise RuntimeError("Notification de l'agent absente du volet")
tap_node(demand)
time.sleep(1.8)
dismiss_capture()
report["ecran_veille"] = texts(nodes())[:12]

before = watch_status()
report["avant"] = {k: before[k] for k in ("local_events", "by_kind", "recorded_total")}
if not any("Veille du Pixel" in t for t in report["ecran_veille"]):
    raise RuntimeError("Ecran Veille non atteint : " + str(report["ecran_veille"]))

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
