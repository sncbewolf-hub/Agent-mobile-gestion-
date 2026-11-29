"""Deploiement PC de la 0.42 : live_control, cache d'images, parametre after_pts du recepteur.

Chaque fichier touche est d'abord copie en .before-042. Le relais de commandes (8791)
n'est pas concerne ; seul le recepteur video (18793) est arrete pour recharger son code,
et control_begin le relance. Usage : python apply_042_pc.py <sha> [--restore]
"""
import py_compile, shutil, subprocess, sys, urllib.request
from pathlib import Path

ROOT = Path(r'D:\BEWOLF_TANIERE\work\atlas-mobile')
VIDEO = ROOT / 'staging' / 'pilotage-h264-030'
TARGETS = {'live_control.py': ROOT / 'live_control.py', 'live_frames.py': VIDEO / 'live_frames.py'}
RELAY = VIDEO / 'h264_relay.py'

def backup(path):
    copy = path.with_name(path.name + '.before-042')
    if not copy.exists():
        shutil.copy2(path, copy)
    return copy

def stop_receiver():
    script = ("Get-CimInstance Win32_Process -Filter \"Name='python.exe' OR Name='pythonw.exe'\" | "
              "Where-Object { $_.CommandLine -like '*h264_relay.py*' } | "
              "ForEach-Object { Stop-Process -Id $_.ProcessId -Force; 'arrete PID ' + $_.ProcessId }")
    out = subprocess.run(['powershell', '-NoProfile', '-Command', script], capture_output=True, text=True)
    print('RECEPTEUR', (out.stdout.strip() or 'aucun processus'), flush=True)

if '--restore' in sys.argv:
    for path in list(TARGETS.values()) + [RELAY]:
        copy = path.with_name(path.name + '.before-042')
        if copy.exists():
            shutil.copy2(copy, path)
            print('RESTAURE', path.name, flush=True)
    stop_receiver()
    raise SystemExit(0)

sha = sys.argv[1]
base = 'https://raw.githubusercontent.com/sncbewolf-hub/Agent-mobile-gestion-/%s/pc/' % sha
for name, path in TARGETS.items():
    backup(path)
    data = urllib.request.urlopen(base + name, timeout=30).read()
    path.write_bytes(data)
    print('ECRIT', name, len(data), 'octets', flush=True)

original = backup(RELAY)
text = original.read_bytes().decode('utf-8')
eol = '\r\n' if '\r\n' in text else '\n'
edits = [
    ('lecture du parametre',
     'after_received=float(request.query.get("after_received","0"))',
     'after_received=float(request.query.get("after_received","0"))' + eol
     + '        after_pts=int(request.query.get("after_pts","-1"))'),
    ('controle du parametre',
     'and after>=-1 and after_received>=0):',
     'and after>=-1 and after_received>=0 and after_pts>=-1):'),
    ('choix de l image',
     'frame=LIVE_FRAMES.snapshot(max_age,after,after_received)',
     'frame=await asyncio.to_thread(LIVE_FRAMES.snapshot,max_age,after,after_received,after_pts)'),
    ('en-tete de capture',
     '"X-Frame-Age-Ms":str(frame["age_ms"]),',
     '"X-Frame-Age-Ms":str(frame["age_ms"]),' + eol
     + '                "X-Frame-Source-Pts-Us":str(frame["source_pts_us"]),'),
]
for label, old, new in edits:
    if text.count(old) != 1:
        raise SystemExit('Ancre absente ou multiple dans h264_relay.py : ' + label)
    text = text.replace(old, new)
    print('CORRECTIF relais', label, flush=True)
RELAY.write_bytes(text.encode('utf-8'))

for path in list(TARGETS.values()) + [RELAY]:
    py_compile.compile(str(path), doraise=True)
print('COMPILATION PYTHON OK', flush=True)
test = subprocess.run([sys.executable, str(VIDEO / 'test_live_frames.py')], capture_output=True, text=True, cwd=str(VIDEO))
print('TEST_CACHE', test.returncode, (test.stdout.strip() or test.stderr.strip())[-300:], flush=True)
if test.returncode != 0:
    raise SystemExit('Test du cache en echec : restaurer avec --restore')
stop_receiver()
print('DEPLOIEMENT PC TERMINE', flush=True)
