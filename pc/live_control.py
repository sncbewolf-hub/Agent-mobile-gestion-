"""Use the continuously decoded video, never silently replay a device action.

0.42 : avec un telephone 0.42 ou plus, une action est UN aller-retour. La cible et l'attente
de l'ecran attendu sont evaluees sur le telephone, et l'image rendue est choisie par son heure
de capture, posterieure a la fin du geste. Avec un telephone plus ancien, l'ancien chemin est
conserve tel quel.
"""
import argparse,base64,json,re,time
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import urlopen

ROOT=Path(__file__).resolve().parent
_VERSIONS={}

def viewer_url():
    text=(ROOT/'private/video-receiver-runtime.log').read_text(encoding='utf-8',errors='replace')
    urls=re.findall(r'VIDEO_VIEWER=(http://127\.0\.0\.1:18793/v/[A-Za-z0-9_-]+)',text)
    if not urls:raise RuntimeError('Video receiver not configured')
    return urls[-1]

def frame(after_received=0,after_sequence=-1,wait=2.5,max_age=1.5,after_pts=-1):
    q=urlencode(dict(after_received=after_received,after_sequence=after_sequence,wait=wait,max_age=max_age,after_pts=int(after_pts)))
    with urlopen(viewer_url()+'/frame?'+q,timeout=wait+2) as response:
        data=response.read(2_000_001)
        if len(data)>2_000_000 or not data.startswith(b'\xff\xd8'):raise RuntimeError('Invalid JPEG frame')
        meta={'mime':'image/jpeg','source':'continuous_h264','width':int(response.headers['X-Frame-Width']),
            'height':int(response.headers['X-Frame-Height']),'frame_sequence':int(response.headers['X-Frame-Sequence']),
            'received_monotonic':float(response.headers['X-Frame-Received-Monotonic']),
            'age_ms_at_receiver':float(response.headers['X-Frame-Age-Ms'])}
        if response.headers.get('X-Frame-Source-Pts-Us') is not None:
            meta['source_pts_us']=int(response.headers['X-Frame-Source-Pts-Us'])
        # Decode age is not used as capture time: retain the packet's actual arrival.
        if time.monotonic()-meta['received_monotonic']>max_age:raise RuntimeError('Frame became stale during transfer')
        return data,meta

def receiver_pts():
    """Heure de capture de la derniere image decodee, ou None."""
    try:
        with urlopen(viewer_url()+'/status',timeout=2) as response:
            return json.load(response).get('live_cache',{}).get('source_pts_us')
    except Exception:
        return None

def phone_version(device):
    """Version annoncee par le telephone au relais, sous forme (majeur, mineur)."""
    import gateway_cli as g
    cached=_VERSIONS.get(device)
    if cached and time.monotonic()-cached[1]<30:return cached[0]
    version=(0,0)
    try:
        for entry in g.api('status',{}).get('devices',[]):
            if entry.get('device')==device:
                found=re.match(r'(\d+)\.(\d+)',str(entry.get('capabilities',{}).get('app_version','')))
                if found:version=(int(found.group(1)),int(found.group(2)))
    except Exception:
        pass
    _VERSIONS[device]=(version,time.monotonic())
    return version

def _expectations(expect):
    conditions=[expect] if isinstance(expect,dict) else expect
    allowed={'id','text','description','package','editable','clickable','enabled'}
    if not isinstance(conditions,list) or not conditions or len(conditions)>8:
        raise ValueError('Specify one to eight explicit UI conditions')
    for condition in conditions:
        if not isinstance(condition,dict) or not condition or set(condition)-allowed:
            raise ValueError('Unsupported UI condition')
        if not set(condition)&{'id','text','description','package'}:
            raise ValueError('UI condition requires an identifiable target')
    return conditions

def wait_for_screen(device,expect,timeout=3.0):
    """Read only: wait for explicit visible UI evidence; never replay an action."""
    import gateway_cli as g
    conditions=_expectations(expect)
    if not isinstance(timeout,(int,float)) or isinstance(timeout,bool) or not 0<timeout<=10:
        raise ValueError('UI wait must be between zero and ten seconds')
    started=time.monotonic();deadline=started+timeout;reads=0
    while True:
        remaining=deadline-time.monotonic()
        if remaining<=0:raise TimeoutError('Expected screen absent; no action repeated')
        view=g.command(device,'screen',{},timeout_seconds=remaining);reads+=1
        nodes=view.get('nodes',[])
        if time.monotonic()<=deadline and all(any(
            all(node.get(k)==v for k,v in condition.items()) for node in nodes
        ) for condition in conditions):
            return view,{'ui_ready':True,'ui_wait_ms':round((time.monotonic()-started)*1000,1),'ui_reads':reads}
        time.sleep(min(.04,max(0,deadline-time.monotonic())))

# Une image sortie de l'encodeur moins de 100 ms apres le geste peut avoir ete capturee avant lui.
ENCODE_MARGIN_US=100_000

def _fresh_frame(fence_us,observed,phone_clock):
    """Image posterieure au geste.

    Avec un telephone 0.43 ou plus, chaque image porte l'horloge du telephone a sa sortie de
    l'encodeur : on exige une image sortie apres la fin du geste, marge d'encodage comprise.
    L'horodatage d'encodeur des versions precedentes ne suit pas l'heure reelle (mesure sur le
    Pixel : plusieurs secondes de retard apres un ecran fixe) ; on garde alors l'heure d'arrivee.
    """
    if phone_clock and fence_us is not None:
        latest=receiver_pts()
        if latest is not None and abs(latest-fence_us)<30_000_000:
            try:
                data,meta=frame(after_pts=fence_us+ENCODE_MARGIN_US,wait=1.5)
                meta['fence']='phone_clock'
                return data,meta
            except Exception:
                data,meta=frame(after_received=observed,wait=1.0)
                meta['fence']='arrival_after_clock_timeout'
                return data,meta
    data,meta=frame(after_received=observed)
    meta['fence']='arrival'
    return data,meta

def command_and_frame(device,op,payload,expect=None,ui_timeout=3.0):
    import gateway_cli as g
    if op not in ('home','back','tap','swipe','text'):raise ValueError('Unsupported action')
    payload=dict(payload)
    if expect is not None:_expectations(expect)
    if not isinstance(ui_timeout,(int,float)) or isinstance(ui_timeout,bool) or not 0<ui_timeout<=10:
        raise ValueError('UI wait must be between zero and ten seconds')
    if phone_version(device)<(0,42):
        return _legacy_command_and_frame(device,op,payload,expect,ui_timeout)
    started=time.monotonic();trips=1
    target=payload.get('target')
    if target is not None:
        if op!='tap' or not isinstance(target,dict) or not target:
            raise ValueError('An explicit UI target is supported only for tap')
        if set(target)-{'id','text','description','package'}:raise ValueError('Unsupported target fields')
    fenced={'display_width','display_height','display_rotation'}<=set(payload) or {'image_width','image_height'}<=set(payload)
    if op in ('tap','swipe') and target is None and not fenced:
        # Coordonnees sans aucune reference : la garde de rotation exige la geometrie courante.
        geometry=g.command(device,'screen',{'compact':True});trips+=1
        for field in ('display_width','display_height','display_rotation'):payload[field]=geometry[field]
    if expect is not None:
        payload['wait_for']=expect
        payload['wait_ms']=int(min(5000,ui_timeout*1000))
    result=g.command(device,op,payload)
    completed=time.monotonic()
    if not result.get('ok'):raise RuntimeError('Device did not accept the action; not replayed')
    try:
        verification={'ui_ready':None}
        observed=completed
        fence=result.get('action_done_us')
        if expect is not None:
            waited=result.get('wait') or {}
            if waited.get('matched'):
                verification={'ui_ready':True,'ui_wait_ms':waited.get('waited_ms'),'ui_reads':waited.get('reads'),'ui_wait':'phone'}
                fence=waited.get('ui_ready_us',fence)
            else:
                remaining=ui_timeout-(time.monotonic()-completed)-waited.get('waited_ms',0)/1000
                if remaining<=.05:raise TimeoutError('Expected screen absent; no action repeated')
                after,verification=wait_for_screen(device,expect,min(10,remaining))
                verification['ui_wait']='phone_then_pc'
                observed=time.monotonic()
                fence=after.get('clock_us',None)
        data,meta=_fresh_frame(fence,observed,phone_version(device)>=(0,43))
        meta.update(action=op,action_confirmed=True,command_ms=round((completed-started)*1000,1),
            action_to_view_ms=round((time.monotonic()-completed)*1000,1),round_trips=trips,
            display_width=result.get('display_width'),display_height=result.get('display_height'),
            display_rotation=result.get('display_rotation'),package=result.get('package'))
        if 'target_bounds' in result:meta['target_bounds']=result['target_bounds']
        if 'phone_ms' in result:meta['phone_ms']=result['phone_ms']
        meta.update(verification)
        return data,meta
    except Exception as e:
        raise RuntimeError('Action accepted, expected UI or fresh view unavailable; do not repeat action: '+str(e)) from e

def _legacy_command_and_frame(device,op,payload,expect=None,ui_timeout=3.0):
    """Chemin d'avant 0.42, inchange : lecture d'ecran, action, attente par relecture."""
    import gateway_cli as g
    started=time.monotonic()
    # A fresh native view supplies the rotation fence; image coordinates must name their scale.
    geometry=g.command(device,'screen',{})
    expected_package=payload.pop('expected_package',None)
    target=payload.pop('target',None)
    packages={n.get('package') for n in geometry.get('nodes',[])}
    if expected_package and expected_package not in packages:
        raise RuntimeError('Application changed since the view; refresh before acting')
    if target is not None:
        if op!='tap' or not isinstance(target,dict) or not target:
            raise ValueError('An explicit UI target is supported only for tap')
        allowed={'id','text','description','package'}
        if set(target)-allowed:raise ValueError('Unsupported target fields')
        matches=[n for n in geometry.get('nodes',[]) if n.get('clickable') and n.get('enabled',True)
            and all(n.get(k)==v for k,v in target.items())]
        if len(matches)!=1:raise RuntimeError('Visible enabled UI target is not unique; action refused')
        bounds=list(map(int,re.findall(r'\d+',matches[0]['bounds'])))
        payload.update(x=(bounds[0]+bounds[2])//2,y=(bounds[1]+bounds[3])//2)
        payload.pop('image_width',None);payload.pop('image_height',None)
    for field in ('display_width','display_height','display_rotation'):
        if field not in geometry:raise RuntimeError('Pixel requires rotation-aware 0.38 before live actions')
        if field not in payload:payload[field]=geometry[field]
    result=g.command(device,op,payload)
    completed=time.monotonic()
    if not result.get('ok'):raise RuntimeError('Device did not accept the action; not replayed')
    try:
        verification={'ui_ready':None}
        observed=completed
        if expect is not None:
            after,verification=wait_for_screen(device,expect,ui_timeout)
            observed=time.monotonic()
        data,meta=frame(after_received=observed)
        meta.update(action=op,action_confirmed=True,command_ms=round((completed-started)*1000,1),
            action_to_view_ms=round((time.monotonic()-completed)*1000,1),round_trips=2,fence='arrival',
            display_width=geometry['display_width'],display_height=geometry['display_height'],
            display_rotation=geometry['display_rotation'])
        meta.update(verification)
        return data,meta
    except Exception as e:
        raise RuntimeError('Action accepted, expected UI or fresh view unavailable; do not repeat action: '+str(e)) from e

def main():
    p=argparse.ArgumentParser();p.add_argument('op',choices=('view','home','back','tap','swipe','text'));p.add_argument('--device',default='545ecd34-7317-438a-8a80-389577664f07');p.add_argument('--payload',default='{}');p.add_argument('--out')
    p.add_argument('--expect',help='JSON object or list of explicit UI conditions');p.add_argument('--ui-timeout',type=float,default=3.0)
    args=p.parse_args();start=time.monotonic()
    expect=json.loads(args.expect) if args.expect else None
    data,meta=frame() if args.op=='view' else command_and_frame(args.device,args.op,json.loads(args.payload),expect=expect,ui_timeout=args.ui_timeout)
    if args.out:Path(args.out).write_bytes(data);meta['file']=str(Path(args.out).resolve())
    else:meta['base64']=base64.b64encode(data).decode()
    meta['elapsed_ms']=round((time.monotonic()-start)*1000,1)
    print(json.dumps(meta))

if __name__=='__main__':main()
