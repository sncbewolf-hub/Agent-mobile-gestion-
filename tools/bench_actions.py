"""Mesure d'un enchainement reel : accueil -> appui sur Telephone -> ecran attendu.

Sert a comparer deux versions avec le meme scenario. Chaque action passe par
live_control.command_and_frame, qui rend une image posterieure a l'action.
Usage : python bench_actions.py [iterations]
"""
import json,statistics,sys,time
import gateway_cli as g
import live_control as lc

D='545ecd34-7317-438a-8a80-389577664f07'
N=int(sys.argv[1]) if len(sys.argv)>1 else 8
LAUNCHER='com.google.android.apps.nexuslauncher'
DIALER='com.google.android.dialer'

state=g.command(D,'network',{})
print('ETAT',json.dumps({k:state.get(k) for k in ('build','pilotage_state','video_phase')}),flush=True)
started_video=False
if state.get('video_phase')!='streaming':
    begin=g.command(D,'control_begin',{})
    print('CONTROL_BEGIN',json.dumps(begin,ensure_ascii=False),flush=True)
    started_video=begin.get('video')=='streaming'
    if not started_video:raise SystemExit('Video non demarree : mesure impossible')

rows=[]
try:
    for i in range(N):
        t=time.perf_counter()
        _,home=lc.command_and_frame(D,'home',{},expect={'package':LAUNCHER})
        home_ms=(time.perf_counter()-t)*1000
        time.sleep(.6)
        t=time.perf_counter()
        _,tap=lc.command_and_frame(D,'tap',{'expected_package':LAUNCHER,
            'target':{'package':LAUNCHER,'text':'Téléphone'}},expect={'package':DIALER})
        tap_ms=(time.perf_counter()-t)*1000
        rows.append((home_ms,tap_ms,home,tap))
        print('ITERATION',i+1,json.dumps({'home_ms':round(home_ms),'tap_ms':round(tap_ms),
            'tap_command_ms':tap.get('command_ms'),'tap_action_to_view_ms':tap.get('action_to_view_ms'),
            'round_trips':tap.get('round_trips'),'fence':tap.get('fence'),'ui_wait':tap.get('ui_wait'),
            'ui_wait_ms':tap.get('ui_wait_ms'),'ui_reads':tap.get('ui_reads'),'package':tap.get('package'),
            'phone_ms':tap.get('phone_ms'),'home_fence':home.get('fence'),'home_view_ms':home.get('action_to_view_ms')}),flush=True)
        time.sleep(.6)
    lc.command_and_frame(D,'home',{},expect={'package':LAUNCHER})
finally:
    if started_video:
        print('CONTROL_END',json.dumps(g.command(D,'control_end',{})),flush=True)

def stats(values):
    values=sorted(values)
    return {'min':round(values[0]),'mediane':round(statistics.median(values)),'max':round(values[-1])}
print('RESUME',json.dumps({'iterations':len(rows),'build':state.get('build'),
    'home_ms':stats([r[0] for r in rows]),'tap_ms':stats([r[1] for r in rows]),
    'enchainement_ms':stats([r[0]+r[1] for r in rows])}),flush=True)
