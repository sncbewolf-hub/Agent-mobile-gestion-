"""Verifications de la 0.42 sur le telephone reel, hors mesure de vitesse.

1. lecture d'ecran fraiche juste apres une action (defaut d'arbre perime de la 0.41) ;
2. cible resolue sur le telephone, refus d'une cible absente sans aucun geste ;
3. attente evaluee sur le telephone, y compris le cas non atteint ;
4. concordance des horloges : fin du geste et heure de capture des images ;
5. veille 0.41 intacte ; arret video independant du pilotage.
Usage : python test_042.py
"""
import json,time
import gateway_cli as g
import live_control as lc

D='545ecd34-7317-438a-8a80-389577664f07'
LAUNCHER='com.google.android.apps.nexuslauncher'
DIALER='com.google.android.dialer'
report={}

def show(name,value):
    report[name]=value
    print(name,json.dumps(value,ensure_ascii=False),flush=True)

state=g.command(D,'network',{})
show('etat',{k:state.get(k) for k in ('build','pilotage_state','accessibility_bound','video_phase')})
show('version_vue_par_le_pc',lc.phone_version(D))

# 1 + 2 + 3 : une action, un aller-retour, puis lecture immediate
g.command(D,'home',{'wait_for':{'package':LAUNCHER},'wait_ms':3000});time.sleep(.5)
t=time.perf_counter()
r=g.command(D,'tap',{'expected_package':LAUNCHER,'target':{'package':LAUNCHER,'text':'Téléphone'},
    'wait_for':{'package':DIALER},'wait_ms':4000})
show('appui_cible',{'ms':round((time.perf_counter()-t)*1000),'ok':r.get('ok'),'target_bounds':r.get('target_bounds'),
    'package':r.get('package'),'wait':r.get('wait'),'a_action_done_us':'action_done_us' in r,
    'geometrie':[r.get('display_width'),r.get('display_height'),r.get('display_rotation')]})
t=time.perf_counter()
view=g.command(D,'screen',{'compact':True})
packages=sorted({n.get('package') for n in view.get('nodes',[])})
show('lecture_immediate',{'ms':round((time.perf_counter()-t)*1000),'noeuds':len(view.get('nodes',[])),
    'paquets':packages,'ecran_a_jour':DIALER in packages,'octets':len(json.dumps(view))})
full=g.command(D,'screen',{})
show('lecture_complete',{'noeuds':len(full.get('nodes',[])),'octets':len(json.dumps(full))})

# cible absente : refus sans geste, l'ecran ne change pas
before=g.command(D,'screen',{'compact':True})
try:
    g.command(D,'tap',{'target':{'text':'Cible-Inexistante-T042'}})
    refused=False;reason=''
except RuntimeError as error:
    refused=True;reason=str(error)[:110]
after=g.command(D,'screen',{'compact':True})
show('cible_absente',{'refusee':refused,'raison':reason,
    'ecran_inchange':[n.get('bounds') for n in before['nodes']]==[n.get('bounds') for n in after['nodes']]})

# attente non atteinte : l'action est faite, le resultat le dit, rien n'est rejoue
t=time.perf_counter()
r=g.command(D,'home',{'wait_for':{'package':'paquet.qui.n.existe.pas'},'wait_ms':700})
show('attente_non_atteinte',{'ms':round((time.perf_counter()-t)*1000),'ok':r.get('ok'),'wait':r.get('wait'),'package':r.get('package')})

# champ de condition invalide : refus avant le geste
try:
    g.command(D,'home',{'wait_for':{'couleur':'rouge'}});invalid=False;why=''
except RuntimeError as error:
    invalid=True;why=str(error)[:90]
show('condition_invalide',{'refusee_avant_geste':invalid,'raison':why})

# 4 : horloges, video active
started=False
if g.command(D,'network',{}).get('video_phase')!='streaming':
    begin=g.command(D,'control_begin',{});started=begin.get('video')=='streaming'
    show('control_begin',begin)
time.sleep(1.5)
samples=[]
for i in range(5):
    r=g.command(D,'home',{})
    pts=lc.receiver_pts()
    samples.append(None if pts is None else round((r['action_done_us']-pts)/1000,1))
    time.sleep(.4)
show('ecart_fin_du_geste_moins_derniere_capture_ms',samples)
data,meta=lc.command_and_frame(D,'tap',{'expected_package':LAUNCHER,'target':{'package':LAUNCHER,'text':'Téléphone'}},expect={'package':DIALER})
show('action_avec_image',{k:meta.get(k) for k in ('command_ms','action_to_view_ms','round_trips','fence','ui_wait','ui_wait_ms','ui_reads','package','source_pts_us','width','height')})
show('image_jpeg',{'octets':len(data),'debut_jpeg':data[:2]==b'\xff\xd8'})
lc.command_and_frame(D,'home',{},expect={'package':LAUNCHER})

# 5 : arret video independant, veille intacte
if started:
    show('control_end',g.command(D,'control_end',{}))
    time.sleep(3)
final=g.command(D,'network',{})
show('apres_arret_video',{k:final.get(k) for k in ('video_phase','pilotage_state','accessibility_bound')})
watch=final['local_watch']
show('veille',{k:watch.get(k) for k in ('enabled','listener_connected','notification_access','content_export','schema','local_events','last_error')})
probe=g.command(D,'network',{'watch':'match','needle':'T154E-OUTLOOK-6X2CD9'})['agent']['probe']
show('sonde_veille_mail_outlook',{'found':probe.get('found'),'content_export':probe.get('content_export')})
print('FIN_TESTS',flush=True)
