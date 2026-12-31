"""A stand-in for the app: answers the Chat's 16 tools; nothing here renders anything."""
import json,re,copy,math
NEG_A="worst quality, low quality, lowres, blurry, jpeg artifacts, bad anatomy, bad hands, extra fingers, watermark, signature, text,"
NEG_D="blurry, low quality, distorted, deformed, watermark, text, oversaturated"
SAMP=['euler','euler_a','heun','dpm++2m','dpm++2m_sde','er_sde','res_multistep','ipndm','lcm']
SFX=['','_karras','_exponential','_sgm_uniform','_bong_tangent','_simple','_beta','_linear_quadratic','_beta57','_radiance_shift']
SCHED=[s+x for s in SAMP for x in (SFX if s!='lcm' else [''])]
SDSCHED=[s+x for s in ['dpm','dpm_sde','dpm3','dpm3_sde','dpmpp_sde','euler_a','euler','lcm','lcm_trailing'] for x in (SFX[:3] if not s.startswith('lcm') else [''])]
def W(n,t,d='',lo=None,hi=None,o=None): return dict(name=n,type=t,default=d,min=lo,max=hi,options=o)
def frame(): return [W('x','float','0.0',-3,0.95),W('y','float','0.0',-3,0.95),W('w','float','1.0',0.05,3),W('h','float','1.0',0.05,3)]
def dit(model,steps,cfg,anima,inpaint=False,edit=False):
    r=[W('auto_crop','bool','false'),W('steps','int',str(steps),1,60),W('seed','int','0'),W('denoise','float','1.0' if edit else '0.65',0,1),W('enlarge','bool','false')]+frame()
    r+=[W('ref_x','float','0.0',0,1),W('ref_y','float','0.0',0,1),W('ref_w','float','1.0',0,1),W('ref_h','float','1.0',0,1),W('ref_max','string','Original',o=['Original','1536','1024','768','512','384']),W('crop_locked','bool','false'),W('pad','string','black',o=['black','blur'])]
    r+=[W('model','string',model),W('scheduler','string','euler',o=SCHED),W('cfg','float',cfg,1,20),W('shift','float','0.0',0,20)]
    if anima: r+=[W('ref_strength','float','1.0',0.1,2)]
    r+=[W('width','int','1024',512,2048),W('height','int','1024',512,2048),W('loras','string','')]
    if anima: r+=ctl(['none','depth','openpose'],'0.6')+[W('keep_body','bool','false')]
    r+=[W('match_colours','bool','false')] if anima else []
    r+=[W('fix_faces','bool','false'),W('fix_hands','bool','false'),W('detail_denoise','float','0.4',0,1),W('fix_seed','int','0')]
    if inpaint: r=[w for w in r if w['name']=='denoise']+[W('only_masked','bool','true'),W('stitch','bool','false')]+[w for w in r if w['name']!='denoise']+[W('ops','string','')]
    return r
def ctl(types,st): return [W('controlnet','string','none',o=types),W('control_strength','float',st,0,2),W('control_image','string',''),W('pose_detector','string','body',o=['body','whole body']),W('ctl_x','float','0'),W('ctl_y','float','0'),W('ctl_w','float','1'),W('ctl_h','float','1')]
def swap(): return [W('auto_crop','bool','false'),W('steps','int','20',1,60),W('cfg','float','7.0',1,20),W('seed','int','0'),W('subseed','int','0'),W('subseed_strength','float','0.0',0,1),W('denoise','float','0.65',0,1),W('scheduler','string','dpm',o=SDSCHED),W('enlarge','bool','false')]+frame()+[W('model','string','absolutereality_swap'),W('width','int','512'),W('height','int','512'),W('loras','string','')]+ctl(['none','canny','depth','openpose'],'1.0')+[W('ip_adapter','string','plus',o=['none','plus','face']),W('ip_scale','float','0.6',0,1.5),W('ip_image','string','')]
WAN=[W('width','int','832',320,1280),W('height','int','480',320,1280),W('loras','string',''),W('seed','int','0'),W('seconds','int','5',0,5),W('smooth','bool','false'),W('parts','int','1',1,10),W('part_prompts','string',''),W('keep_colours','bool','true'),W('x','float','0.0',0,1),W('y','float','0.0',0,1),W('w','float','1.0',0,1),W('h','float','1.0',0,1)]
H3=[W('width','int','832',320,1280),W('height','int','480',320,1280),W('seed','int','0'),W('seconds','string','2.3',o=['0.9','1.6','2.3','3.0','3.8','4.5','5.2','10.1']),W('smooth','bool','false')]
OUT=[W('autosave','bool','true'),W('auto_upscale','bool','false'),W('upscaler','string','upscaler_anime',o=['upscaler_anime','upscaler_realistic']),W('scale','string','4x',o=['2x','3x','4x']),W('auto_colour','bool','false'),W('adjust_colours','bool','false'),W('brightness','float','0',-1,1),W('contrast','float','0',-1,1),W('saturation','float','0',-1,1),W('warmth','float','0',-1,1)]
IMGIN=[('prompt','PROMPT'),('image','IMAGE'),('reference','IMAGE')]
CT=IMGIN+[('control','IMAGE')]
T={'core.prompt':dict(i=[],o=[('prompt','PROMPT')],w=[W('prompt','string',''),W('negative','string','')]),
 'core.image':dict(i=[],o=[('image','IMAGE')],w=[W('uri','string',''),W('drawing','string','')]),
 'core.output':dict(i=[('media','MEDIA')],o=[],w=OUT),
 'animadit.sample':dict(i=CT,o=[('image','IMAGE')],w=dit('anima_turbo_1_2b',10,'1.0',True)),
 'animadit.inpaint':dict(i=IMGIN[:2],o=[('image','IMAGE')],w=dit('anima_turbo_1_2b',10,'1.0',True,True)),
 'moss.sample':dict(i=IMGIN,o=[('image','IMAGE')],w=dit('moss_image',6,'1.0',False)),
 'flux2.sample':dict(i=IMGIN,o=[('image','IMAGE')],w=dit('flux2_klein_4b',4,'1.0',False,edit=True)),
 'sd15swap.sample':dict(i=CT,o=[('image','IMAGE')],w=swap()),
 'wan.sample':dict(i=IMGIN[:2],o=[('video','VIDEO'),('last_frame','IMAGE')],w=WAN),
 'h3.sample':dict(i=IMGIN,o=[('video','VIDEO'),('last_frame','IMAGE')],w=H3)}
SAMPLERS=[t for t in T if t.endswith('.sample') and t[:3] not in('wan','h3.')]+['animadit.inpaint']
def M(i,l,f,s,c,ft=()): return dict(id=i,label=l,family=f,dit=True,native='1024x1024',steps=s,cfg=c,scheduler='euler',features=list(ft))
MODELS=[M('anima_turbo_1_2b','Anima Turbo 1.2b','ANIMA_DIT',10,1),M('moss_image','MOSS-Image SFT (6 to 8-step model)','MOSS',6,1),M('wan22_ti2v_turbo','Wan 2.2 Turbo','WAN',4,1),M('minimax_h3_fast','MiniMax H3','WAN',4,1)]
STY={'ANIMA_DIT':'animadit.sample','MOSS':'moss.sample'}
def R(i,l,a,u=True,f=None): return dict(id=i,label=l,about=a,uses_checkpoint=u,families=f,runs_here=True)
ALLF=['SD15','SD15_SWAP','SDXL','SDXL_SWAP','ANIMA','ZIMAGE','KREA2','ANIMA_DIT','MOSS','IDEOGRAM','FLUX1','H3IMAGE','WAN']
RECIPES=[R('txt2img','Text to image','A prompt in, a picture out. The one to start with.'),
R('img2img','Image to image','A photo from the gallery, re-imagined at the strength you choose.',f=ALLF),
R('inpaint','Inpaint: paint an area to redo','Paint over part of a photo and only that part is re-imagined. Open the sampler and tap Mask to paint.'),
R('upscale','Upscale a photo','A picture from the gallery, enlarged 4x. No checkpoint involved: the upscaler is its own small model, installed under Models.',False),
R('face_edit','Edit a face',"A photo's faces changed by sliders: smile, eyes, gaze, mouth and head turn. No checkpoint involved.",False),
R('animate_portrait','Animate a portrait','A photo of a face moving the way a face moves in a video you choose. No checkpoint involved.',False),
R('swap_t2i','Text to image: LoRA, ControlNet, IP-Adapter','A Swap model (SD 1.5 or SDXL) with LoRAs, a ControlNet and an IP-Adapter reference, all chosen per render on the sampler. Switch each on in its tile.',f=['SD15_SWAP']),
R('swap_i2i','Image to image: LoRA, ControlNet, IP-Adapter','A photo re-imagined by a Swap model, with the same three. ControlNet reads the photo itself unless you give it another picture.',f=['SD15_SWAP']),
R('flux_edit','Image edit','FLUX.2 Klein, FLUX.3 Klein, Qwen Image 2.1, Fibo 2.0 Edit or MiniMax H3 Image, on an 8 Gen 3 or newer (alpha on 8 Gen 3). A photo and a prompt: the whole picture is re-rendered to follow it, rather than nudged. Wire a second picture into the reference port and name them as image 1 and image 2 in the prompt.',f=['FLUX2','QWEN21','FLUX3','FIBO2','H3IMAGE']),
R('remove_bg','Remove background','A photo with its background made transparent, saved as a PNG. Hair and soft edges stay soft. Works on any phone, in a few seconds on an 8 Elite.',False),
R('snapref','Character from one picture','Draw the character of your picture in a new scene, with Anima or MOSS-Image and SnapRef. Hair and face hold; the outfit can change, so describe it in the prompt.',f=['ANIMA_DIT','MOSS']),
R('t2v','Text to video','A prompt into a clip. Wan 2.2 Turbo by default (minutes, much better); switch the video node to Neodragon for 2 s in about 30 s.',False),
R('i2v','Image to video','A picture as the first frame of a clip, moving the way the prompt says. Wan 2.2 Turbo by default; Neodragon on the video node for speed.',False),
R('h3_ref','Reference to video',"Your picture's subject (a person, a pet, a product) in a new scene you describe, with sound, by MiniMax H3 Reference. Slow: about 8 minutes for 1.6 s on an 8 Elite.",False),
R('t2v14','Text to video (14B)','Your picture model makes the first frame from the prompt, then Wan 2.2 14B animates it: the best motion and detail, and slow. Check the picture first: a new one takes seconds, a new clip minutes.'),
R('motion','Motion transfer','Your picture moving like a video you choose: its pose frame by frame, with Wan 2.2 Fun Control.',False),
R('music','Music','A song from a description of its style and your lyrics, made on the phone by ACE-Step 1.5. About 40 s for 30 s of music on an 8 Elite.',False)]
WAN_T="A street musician plays a saxophone under a neon-lit awning on a rainy night in Tokyo, raindrops glittering in the pink and blue light, steam drifting from a food stall behind him while people with umbrellas hurry past. Slow dolly-in from a low angle, shallow depth of field, cinematic colour grade."
WAN_I="The subject comes to life: a slow breath, a slight turn of the head and a soft smile, hair and clothes moving in a light breeze, the light shifting gently across the scene. The camera pushes in slowly and steadily."
class Err(Exception): pass
VIDEO=['wan.sample','h3.sample']; TOLD=dict(anima_turbo_1_2b=['cn','lora'],moss_image=['lora'],wan22_ti2v_turbo=['lora'],minimax_h3_fast=[])
def ditfit(r,w,h):
    """ModelCatalog.ditFit: the pair on the 64 grid nearest the ratio, at most 1.25 times the area; the area breaks a tie."""
    snap=lambda v: min(2048,max(512,(v-512+32)//64*64+512)); C=[(x,snap(int(x/r))) for x in range(512,2049,64)]
    C=[c for c in C if c[0]*c[1]<=w*h*1.25] or C; e=lambda c: abs(math.log(c[0]/c[1])-math.log(r)); b=min(map(e,C))
    return min([c for c in C if e(c)<=b+1e-4],key=lambda c: abs(c[0]*c[1]-w*h))
MIN=re.compile(r'\b(child|children|loli|lolicon|shota|shotacon|underage|toddler|preteen|pre teen|little girl|little boy)\b'); AGE=re.compile(r'\b(\d{1,2})\s*(?:-|\s)?\s*(?:yo|y/o|years?\s*old)\b')
SEX=re.compile(r'\b(nsfw|nude|naked|sex|sexual|porn|explicit|erotic|hentai|lewd|topless|bottomless|nipples?|genitals?|penis|vagina|pussy|cum|orgasm)\b')
def minor(t):
    t=t.lower().replace('_',' ').replace('-',' '); return bool((MIN.search(t) or any(int(a)<18 for a in AGE.findall(t))) and SEX.search(t))
def strings(v):
    if isinstance(v,dict): return ' '.join(strings(x) for x in v.values())
    if isinstance(v,list): return ' '.join(map(strings,v))
    return v if isinstance(v,str) else ''
def S(v): return v if isinstance(v,str) else ('true' if v is True else 'false' if v is False else json.dumps(v,ensure_ascii=False,separators=(',',':')))
class App:
    def __init__(s,flow='txt2img',model='anima_turbo_1_2b',prompt=None,name=None,dirty=False,loras=None,saved=(),att=None,answer='Save first',ran=False):
        s.sel=model; s.name=name; s.saved=list(saved); s.answer=answer; s.att=att or {}; s.loras=dict(loras or {}); s.n=0; s.runs=[]; s.asked=[]; s.files={}
        s.g=s.build(flow); s.recipe=flow; s.dirty=dirty
        if prompt is not None:
            for x in s.g:
                if x['type']=='core.prompt': x['params']['prompt']=prompt
        if ran: s.runs.append(dict(before=True,g=copy.deepcopy(s.g)))
    fam=property(lambda s:next(m for m in MODELS if m['id']==s.sel)['family'])
    def node(s,i): 
        n=next((x for x in s.g if x['id']==i),None); return n
    def pp(s): return dict(prompt='safe, masterpiece, best quality, score_7,' if s.fam=='ANIMA_DIT' else 'a detailed photo,',negative=NEG_A if s.fam=='ANIMA_DIT' else NEG_D)
    def build(s,f):
        N=lambda i,t,p=None,**inp:dict(id=i,type=t,params=dict(p or {}),inputs=inp)
        k=dict(model=s.sel,width='1024',height='1024'); st=STY[s.fam]; out=lambda x:N('output','core.output',media=x)
        im=N('image','core.image',dict(uri='')); P=N('prompt','core.prompt',s.pp())
        if f=='txt2img': return [P,N('generate',st,dict(k,seed='0'),prompt='prompt'),out('generate')]
        if f=='img2img': return [P,im,N('generate',st,dict(k,seed='0',denoise='0.65'),prompt='prompt',image='image'),out('generate')]
        if f=='inpaint': return [P,im,N('inpaint','animadit.inpaint',dict(k,model='anima_turbo_1_2b',seed='0'),prompt='prompt',image='image'),out('inpaint')]
        if f=='upscale': return [im,N('output','core.output',dict(auto_upscale='true'),media='image')]
        if f=='snapref': return [N('prompt','core.prompt',dict(prompt='masterpiece, best quality, score_7, safe, solo, full body, standing, looking at viewer, smile, park, trees, path, day, blue sky, sunlight',negative=NEG_A)),im,N('character',st,dict(k,seed='0'),prompt='prompt',reference='image'),out('character')]
        if f=='flux_edit': return [P,im,N('edit','flux2.sample',dict(model='flux2_klein_4b',width='1024',height='1024',seed='0'),prompt='prompt',image='image'),out('edit')]
        if f in('swap_t2i','swap_i2i'):
            a=dict(model='absolutereality_swap',width='512',height='512',controlnet='none',ip_adapter='none',seed='0'); i2=f=='swap_i2i'
            return [P]+([im] if i2 else [])+[N('generate','sd15swap.sample',a,prompt='prompt',**(dict(image='image') if i2 else {})),out('generate')]
        if f in('t2v','i2v'):
            i2=f=='i2v'; return [N('prompt','core.prompt',dict(prompt=WAN_I if i2 else WAN_T,negative=''))]+([im] if i2 else [])+[N('video','wan.sample',dict(seed='0',seconds='5'),prompt='prompt',**(dict(image='image') if i2 else {})),out('video:video')]
        if f=='remove_bg': return [im,N('cutout','image.cutout',image='image'),out('cutout')]
        if f in[r['id'] for r in RECIPES]: return [P,im,N(f,'other.'+f,prompt='prompt',image='image'),out(f)]
        raise Err('no flow "%s". List_flows / GET /flows names them'%f)
    def eff(s,n):
        t=T.get(n['type']); d={w['name']:w['default'] for w in t['w']} if t else {}; d.update(n['params']); return d
    def canvas(s):
        o=[]
        for n in s.g:
            p=s.eff(n); ws=T.get(n['type'],{}).get('w',[])
            if n['type']=='core.prompt':
                fed=[x for x in s.g if any(v.split(':')[0]==n['id'] for v in x['inputs'].values())]
                if fed and all(x['type'][:3] in('wan','h3.') for x in fed): p.pop('negative',None); ws=[w for w in ws if w['name']!='negative']
            if p.get('uri'): p['uri']='(a picked picture)'
            o.append(dict(id=n['id'],type=n['type'],inputs={k:v.split(':')[0] for k,v in n['inputs'].items()},params=p,widgets=ws))
        return dict(id='current',nodes=o,name=s.name,unsaved=s.dirty,**(dict(last_seed=s.runs[-1]['seed']) if s.told and s.runs and s.runs[-1].get('seed') else {}))
    def brief(s): return dict(nodes=[dict(id=n['id'],type=n['type'],inputs={k:v.split(':')[0] for k,v in n['inputs'].items()}) for n in s.g])
    def checked(s,n,k,v):
        ws=T.get(n['type'],{}).get('w',[]); w=next((w for w in ws if w['name']==k),None)
        if not w: raise Err('node "%s" (%s) has no "%s". It has %s'%(n['id'],n['type'],k,', '.join(x['name'] for x in ws)))
        if w['options'] and k not in('aspect','loras') and v not in w['options']: raise Err('"%s" on "%s" must be one of %s'%(k,n['id'],', '.join(w['options'])))
        if w['type'] in('int','float'):
            try: d=float(v)
            except ValueError: raise Err('"%s" on "%s" must be a number'%(k,n['id']))
            if w['type']=='int' and d!=int(d): raise Err('"%s" on "%s" must be a whole number'%(k,n['id']))
            lo,hi=w['min'],w['max']
            if (lo is not None and d<lo) or (hi is not None and d>hi): raise Err('"%s" on "%s" must be within %s..%s'%(k,n['id'],'…' if lo is None else float(lo),'…' if hi is None else float(hi)))
            return str(int(d)) if w['type']=='int' else v
        return v
    KN=['seed','subseed','subseed_strength','steps','cfg','denoise','scheduler','width','height','aspect','loras']
    def model(s,i):
        m=next((m for m in MODELS if m['id']==i),None)
        if not m: raise Err('model "%s" is not installed. List_models lists what is'%i)
        return m
    fixed=False
    # 8a68c970 and 8ca5747b: what to send in place, and every unwanted setting in one refusal (FlowRequest.nobodyTakes, paramsWithoutNode).
    named=False
    def having(s,k,ts=None): return [n for n in s.g if (ts is None or n['type'] in ts) and any(w['name']==k for w in T.get(n['type'],{}).get('w',[]))]
    def nobody(s,ks):
        q=lambda l:', '.join('"%s"'%x for x in l); size='aspect' in ks and bool(s.having('width',SAMPLERS+VIDEO)); homes={}
        for k in ks:
            if k!='aspect' and s.having(k): homes.setdefault(s.having(k)[0]['id'],[]).append(k)
        no=[k for k in ks if (not size if k=='aspect' else not any(k in v for v in homes.values()))]; o=['no sampler in this flow takes '+q(ks)]
        if no: o.append('Nothing in this flow has it: leave %s out'%q(no) if len(ks)==1 else 'Nothing in this flow has %s: leave %s out'%(q(no),'it' if len(no)==1 else 'them'))
        if size: o.append('Send "width" and "height"'+(' in place of "aspect"' if len(ks)>1 else ''))
        if homes: o.append('Send "params": {'+', '.join('"%s": {%s}'%(i,', '.join('"%s": …'%k for k in v)) for i,v in homes.items())+'}')
        return '. '.join(o)
    def loose(s,p):
        l=[k for k in p if not isinstance(p[k],dict)]
        if not l: return
        ids={n['id'] for n in s.g}; send={}; notes=[]
        for key in l:
            dot=key.split('.')[0] if '.' in key and key.split('.')[0] in ids else None; name=key.split('.',1)[1] if dot else key
            at=[n for n in s.having(name) if dot is None or n['id']==dot]
            if key in ids: notes.append('"%s" is a node: give it an object of its settings'%key)
            elif not at: notes.append('nothing in this flow has "%s": leave it out'%name)
            elif len(at)>1: notes.append('"%s" is on %s: name the one you mean'%(name,' and '.join('"%s"'%n['id'] for n in at)))
            else: send.setdefault(at[0]['id'],{})[name]=p[key]
        raise Err('"params" needs the node\'s id before its settings. '+'. '.join((['Send "params": '+wire(send)] if send else [])+notes))
    def instead(s,k):
        has=lambda name,ts=None: next((n for n in s.g if (ts is None or n['type'] in ts) and any(w['name']==name for w in T.get(n['type'],{}).get('w',[]))),None)
        if k=='aspect': return '. Send "width" and "height"' if has('width',SAMPLERS+VIDEO) else ''
        n=has(k); return '. Send "params": {"%s": {"%s": …}}'%(n['id'],k) if n else ''
    def toolarge(s):
        if any(n['type'] in SAMPLERS for n in s.g): return
        for n in s.g:
            if n['type'] in VIDEO:
                p=s.eff(n); w,h=int(p['width']),int(p['height']); most=1280*704 if n['type']=='wan.sample' else 768*1344
                if w*h>most: raise Err('node "%s": %dx%d is too large. Its limit is 1280x%d worth of pixels'%(n['id'],w,h,most//1280))
    def shaped(s,a,asp):
        wo=[n for n in s.g if n['type'] in SAMPLERS and not any(w['name']=='aspect' for w in T[n['type']]['w'])]; ns=[n for n in wo if 'swap' not in n['type']]
        if not ns: return {}
        def no(why): raise Err('"aspect" %s: %s. Send "width" and "height"'%(asp,why))
        for n in wo:
            if n not in ns: no('node "%s" does not take one'%n['id'])
        for n in ns:
            if n['type'].endswith('.inpaint') and isinstance(a.get('params'),dict) and set(a['params'].get(n['id'],{}))&{'x','y','w','h'}: no('the frame set on "%s" has a shape of its own'%n['id'])
        try: x,y=asp.split(':'); r=float(x)/float(y) if float(x)>0 and float(y)>0 else None
        except ValueError: r=None
        if not r: no('not a shape such as 3:4 or 16:9')
        off=lambda w,h: abs(math.log(w/h/r))>0.04
        sent=[float(S(a[k])) for k in('width','height') if a.get(k) is not None]
        if sent and (len(sent)<2 or off(*sent)): no('does not go with the size sent')
        o={}
        for n in ns:
            w,h=int(n['params'].get('width',1024)),int(n['params'].get('height',1024))
            if sent: o[n['id']]=(w,h); continue
            f=ditfit(r,w,h)
            if off(*f): no('no size near %dx%d has this shape'%(w,h))
            o[n['id']]=f
        return o
    def set_params(s,a):
        if minor(strings(a)): raise Err("refused: Nightmare's agent does not make sexual content involving minors")
        a=copy.deepcopy(a); a.pop('flow',None); im=a.pop('input_images',None)
        bad=sorted(set(a)-set(s.KN+['model','prompt','negative','params','images','videos','stream','graph']))
        if bad: raise Err('unknown field(s): '+', '.join(bad))
        m=s.model(S(a['model'])) if a.get('model') is not None else None
        g0=s.g; s.g=copy.deepcopy(s.g)
        try:
            for k,v in (im if isinstance(im,dict) else {}).items():
                n=s.node(k)
                if not n: raise Err('input_images: no node "%s"'%k)
                if n['type']!='core.image': raise Err('input_images: "%s" is not an image node'%k)
                v=S(v)
                if v.startswith('attachment:'):
                    if v not in s.att: raise Err('no picture "%s" was attached'%v)
                elif v not in s.files: raise Err('no result "%s"'%v)
                n['params']['uri']=v
            if m and m['family'] in STY:
                for n in s.g:
                    if n['type'] in SAMPLERS:
                        old=n['params']; n['type']=STY[m['family']] if not n['type'].endswith('.inpaint') or m['family']!='ANIMA_DIT' else n['type']
                        n['params']={k:v for k,v in old.items() if k in[w['name'] for w in T[n['type']]['w']]}; n['params'].update(model=m['id'],steps=str(m['steps']),cfg='%.1f'%m['cfg'],scheduler='euler')
            ps=[n for n in s.g if n['type']=='core.prompt']
            if ('prompt' in a or 'negative' in a) and not ps: raise Err('this flow has no prompt node')
            for n in ps:
                for k in('prompt','negative'):
                    if a.get(k) is not None: n['params'][k]=S(a[k])
            no=[]
            if s.named and isinstance(a.get('params'),dict): s.loose(a['params'])
            for k in s.KN:
                if a.get(k) is None: continue
                pic=any(n['type'] in SAMPLERS for n in s.g); among=SAMPLERS if pic or not s.fixed else VIDEO
                tk=[n for n in s.g if n['type'] in among and any(w['name']==k for w in T[n['type']]['w'])]
                sizes=s.shaped(a,S(a[k])) if s.fixed and k=='aspect' else {}
                if s.named and not tk and not sizes: no.append(k); continue
                if not tk and not sizes: raise Err('no sampler in this flow takes "%s"'%k+(s.instead(k) if s.fixed else ''))
                for i,(w,h) in sizes.items(): s.node(i)['params'].update(width=str(w),height=str(h))
                for n in tk: n['params'][k]=s.checked(n,k,S(a[k]))
            if no: raise Err(s.nobody(no))
            if s.fixed and (a.get('width') is not None or a.get('height') is not None): s.toolarge()
            pr=a.get('params')
            for i,p in (pr if isinstance(pr,dict) else {}).items():
                if not isinstance(p,dict): raise Err('params.%s must be an object'%i)
                n=s.node(i)
                if not n: raise Err('params: no node "%s" in this flow'%i)
                bad=[k for k in p if s.named and T.get(n['type']) and not any(w['name']==k for w in T[n['type']]['w'])]
                if bad: raise Err('node "%s" (%s) has no %s. It has %s'%(i,n['type'],', '.join('"%s"'%k for k in bad),', '.join(w['name'] for w in T[n['type']]['w'])))
                for k,v in p.items():
                    v=S(v)
                    if k=='uri' and v in('(a picked picture)','a picked picture') and n['params'].get('uri'): continue
                    if k in('uri','drawing','control_image','ip_image') and v and v!=n['params'].get(k): raise Err('"%s" on "%s" cannot be set to a file. Place a picture with input_images, or ask the person to pick the file'%(k,i))
                    n['params'][k]=s.checked(n,k,v)
        except Err: s.g=g0; raise
        s.dirty=True; return s.brief()
    def call(s,name,a):
        try: return getattr(s,'t_'+name)(a) if hasattr(s,'t_'+name) else dict(error='no tool "%s"'%name)
        except Err as e: return dict(error=str(e))
        except KeyError as e: return dict(error='bad arguments: No value for %s'%e.args[0])
    def t_list_models(s,a): return dict(models=[dict(m,features=TOLD[m['id']]) for m in MODELS] if s.fixed else MODELS)
    def t_list_flows(s,a): return dict(recipes=RECIPES,saved=['current']+['saved:'+x for x in s.saved])
    brief_canvas=False
    def t_get_canvas(s,a): return short(s.canvas()) if s.brief_canvas else s.canvas()
    def t_new_flow(s,a):
        f=S(a['flow']); 
        if f.startswith('saved:'):
            if f[6:] not in s.saved: raise Err('no saved flow "%s"'%f[6:])
            g=s.build('txt2img'); nm=f[6:]
        elif f=='current': g=copy.deepcopy(s.g); nm=s.name
        else: g=s.build(f); nm=None
        m=S(a['model']) if a.get('model') else None
        if m: s.model(m)
        if s.dirty:
            s.asked.append('unsaved')
            if s.answer=='Cancel': raise Err('the person cancelled. The canvas was left as it was')
            if s.answer=='Save first': s.saved.append(s.name or s.recipe+'_01')
        s.g=g; s.name=nm; s.recipe=f; s.dirty=False
        if m: s.set_params(dict(model=m))
        return dict(s.brief(),opened=f)
    def t_set_params(s,a): return s.set_params(a)
    def t_add_node(s,a):
        t=S(a['type'])
        if t not in T: raise Err('no node type "%s"'%t)
        b=t.split('.')[1] if t.startswith('core.') else t.split('.')[0]; i=b; k=2
        while s.node(i): i=b+str(k); k+=1
        s.g.append(dict(id=i,type=t,params=s.pp() if t=='core.prompt' else {},inputs={}))
        if isinstance(a.get('params'),dict) and a['params']:
            try: s.set_params(dict(params={i:a['params']}))
            except Err: s.g=[n for n in s.g if n['id']!=i]; raise
        s.dirty=True; return dict(id=i)
    def t_connect(s,a):
        f,to,po=S(a['from']),S(a['to']),S(a['port']); fn,_,fp=f.partition(':'); x,y=s.node(fn),s.node(to)
        if not x: raise Err('no node "%s"'%fn)
        if not y: raise Err('no node "%s"'%to)
        ins=T.get(y['type'],dict(i=[]))['i']; it=dict(ins).get(po)
        if not it: raise Err('"%s" has no input "%s". It has %s'%(to,po,', '.join(k for k,_ in ins)))
        outs=T.get(x['type'],dict(o=[]))['o']; lst=', '.join('%s (%s)'%o for o in outs); fit=lambda t:t==it or it=='MEDIA' and t in('IMAGE','VIDEO')
        if fp:
            if fp not in dict(outs): raise Err('"%s" has no output "%s". It has %s'%(fn,fp,lst))
            o=(fp,dict(outs)[fp])
        else:
            o=next((o for o in outs if fit(o[1])),outs[0] if len(outs)==1 else None)
            if not o: raise Err('no output of "%s" fits %s port "%s". It has %s'%(fn,it,po,lst or 'none'))
        if fn==to: raise Err('a node cannot feed itself')
        if not fit(o[1]): raise Err('%s does not fit a %s port'%(o[1],it))
        def up(i,seen=()): return i==to or any(up(v.split(':')[0]) for v in (s.node(i) or dict(inputs={}))['inputs'].values())
        if up(fn): raise Err('that would make a loop')
        y['inputs'][po]=fn+':'+o[0]
        if po=='control' and y['params'].get('controlnet','none')=='none': y['params']['controlnet']='canny' if 'swap' in y['type'] else 'depth'
        if po=='reference' and 'swap' in y['type'] and y['params'].get('ip_adapter')=='none': y['params']['ip_adapter']='plus'
        s.dirty=True; return s.brief()
    def t_disconnect(s,a):
        n=s.node(S(a['to'])); p=S(a['port'])
        if n: n['inputs'].pop(p,None); n['params'].update({'controlnet':'none'} if p=='control' else {})
        s.dirty=True; return s.brief()
    def t_remove_node(s,a):
        i=S(a['id'])
        if not s.node(i): raise Err('no node "%s"'%i)
        s.g=[n for n in s.g if n['id']!=i]
        for n in s.g: n['inputs']={k:v for k,v in n['inputs'].items() if v.split(':')[0]!=i}
        s.dirty=True; return s.brief()
    def t_save_flow(s,a):
        nm=S(a.get('name') or '').strip() or s.name or s.recipe.replace('saved:','')+'_01'
        if not re.fullmatch(r'[A-Za-z0-9 _-]+',nm): raise Err('bad flow name: letters, digits, spaces, - and _')
        if nm in s.saved and nm!=s.name: s.asked.append('replace')
        if nm not in s.saved: s.saved.append(nm)
        s.name=nm; s.dirty=False; return dict(saved=nm)
    def t_run(s,a):
        rolled=lambda p:int(p.get('seed') or 0) or 258620+7919*s.n
        outs=[n for n in s.g if n['type']=='core.output' and n['inputs'].get('media')]
        if not outs: return dict(error='nothing reaches an Output node. Add one and wire the sampler into it')
        log=[]
        for n in s.g:
            if n['type']=='core.image' and not n['params'].get('uri'): return dict(results=[],log_tail=['image: no picture picked'],error='node "%s": pick a picture first'%n['id'])
            mo=n['params'].get('model')
            if mo and mo not in[m['id'] for m in MODELS]: return dict(error='%s is not installed. The app is asking the person to download it'%dict(flux2_klein_4b='FLUX.2 Klein 4B',absolutereality_swap='AbsoluteReality Swap').get(mo,mo))
            if n['type'].endswith('.sample') and not n['inputs'].get('prompt'): return dict(error='node "%s": the prompt input is not connected'%n['id'])
            for l in [x for x in n['params'].get('loras','').split(',') if x.strip()]:
                if l.strip().split('@')[0] not in s.loras: return dict(results=[],log_tail=[],error='node "%s": the LoRA %s is not on the phone'%(n['id'],l.strip().split('@')[0]))
            p=s.eff(n)
            if n['type'].endswith(('.sample','.inpaint')): log.append('%s: %sx%s%s'%(n['id'],p['width'],p['height'],', %s steps, cfg %s, seed %d'%(p['steps'],p['cfg'],rolled(p)) if 'steps' in p else ', %s s'%p['seconds']))
        q0=next((s.eff(n) for n in s.g if n['type'].endswith(('.sample','.inpaint'))),{}); sd=rolled(q0) if q0 else None
        s.n+=1; u='/results/r%d/output.png'%s.n; s.files[u]=1; s.runs.append(dict(g=copy.deepcopy(s.g),seed=sd))
        q=next((s.eff(n) for n in s.g if n['type'].endswith(('.sample','.inpaint'))),dict(width='4096',height='4096'))
        return dict(results=[dict(node='output',w=int(q['width']),h=int(q['height']),url=u,**(dict(seed=sd) if s.told and sd else {}))],log_tail=log+['output: kept in Results'])
    def t_list_loras(s,a): return dict(loras=[dict(name=k,**(dict(note=v,trigger=v.split('\n')[0]) if v else {})) for k,v in s.loras.items()])
    def t_search_loras(s,a):
        q=S(a['query'])
        n=next((n for n in s.g if n['type'] in SAMPLERS),None)
        if not n: raise Err('the canvas has no sampler. Open a flow first')
        fam={'animadit':'Anima','moss':'MOSS','flux2':'FLUX.2 Klein','sd15swap':'SD 1.5'}[n['type'].split('.')[0]]
        if fam=='MOSS': raise Err('MOSS does not take LoRAs from the online search')
        src='huggingface' if S(a.get('source','')).lower()=='huggingface' else 'civitai'; w=re.sub(r'[^a-z0-9]+','_',q.lower()).strip('_') or 'style'; tr=w.replace('_',' ')
        s.hits={'1840211':(w+'_anima.safetensors',tr+' style'),'1799034':('soft_'+w+'.safetensors','soft '+tr)}
        return dict(family=fam,hits=[dict(source=src,id='1840211',name=q.title()+' Style',creator='mirelle',downloads=8421,versions=[dict(id='2082310',name='v1.0',base='Anima',mb=145,trigger=[tr+' style'])]),dict(source=src,id='1799034',name='Soft '+q.title(),creator='kuromaru',downloads=1203,versions=[dict(id='2036120',name='v2',base='Anima',mb=72,trigger=['soft '+tr])])])
    hits={}; told=False   # told: the seed in each result and in get_canvas
    def t_download_lora(s,a):
        a['source']; i=S(a['id'])
        if i not in s.hits: raise Err('no CivitAI model %s for Anima'%i)
        if a.get('version') and S(a['version']) not in({'1840211':'2082310','1799034':'2036120'}[i],): raise Err('no downloadable .safetensors in %s (version %s)'%(s.hits[i][0],S(a['version'])))
        f,t=s.hits[i]; s.loras[f]=t; return dict(installed=[f],trigger=[t],notes={f:t})
    def t_delete_lora(s,a):
        n=S(a['name'])
        if n not in s.loras: raise Err('no installed LoRA "%s"'%n)
        s.asked.append('delete')
        if s.answer=='Cancel': raise Err('the person kept it')
        del s.loras[n]; return dict(deleted=n)
    def t_civitai_settings(s,a):
        S(a['query']); return dict(error='CivitAI does not serve this region (HTTP 451)')
HIDE={'auto_crop','x','y','w','h','ref_x','ref_y','ref_w','ref_h','ref_max','crop_locked','pad','ctl_x','ctl_y','ctl_w','ctl_h','drawing','ops','control_image','ip_image','match_colours','fix_seed','detail_denoise','keep_body','pose_detector','subseed','subseed_strength','part_prompts','keep_colours','adjust_colours','brightness','contrast','saturation','warmth','only_masked','stitch','ref_strength','shift','control_strength','ip_scale'}
def short(c):
    """The canvas in a short form: each node's wires and "setting": [value now, what it takes]; the rarely used settings by name only; samplers as names + endings."""
    o=[]
    for n in c['nodes']:
        d={}; more=[]
        for w in n['widgets']:
            k=w['name']; v=n['params'].get(k,w['default'])
            if k in HIDE and v==w['default']: more.append(k); continue
            if k=='scheduler': t='one of '+' '.join(sorted({x.split('_karras')[0] for x in w['options'] if x.endswith('_karras')}|{'lcm'}))+'; may end in '+' '.join(sorted({x[5:] for x in w['options'] if x.startswith('euler_') and not x.startswith('euler_a')}))
            elif w['options']: t='one of '+' | '.join(w['options'])
            elif w['type'] in('int','float') and w['min'] is not None: t='%g to %g'%(w['min'],w['max'])
            elif w['type']=='bool': t='true | false'
            else: t=None
            d[k]=[v,t] if t else v
        x=dict(id=n['id'],type=n['type'],inputs=n['inputs'],settings=d)
        if more: x['more_settings']=more
        o.append(x)
    return dict(name=c['name'],unsaved=c['unsaved'],nodes=o)
def wire(o): return json.dumps(o,ensure_ascii=False,separators=(',',':')).replace('/','\\/')   # org.json writes / as \/
if __name__=='__main__':
    x=App(); print('short canvas',len(wire(short(x.canvas()))),wire(short(x.canvas())))
    for n in('list_models','list_flows','get_canvas','list_loras'): print(n,len(wire(x.call(n,{}))),'characters')
    print(x.call('set_params',dict(steps=12,params=dict(generate=dict(seed='7'))))); print(x.call('set_params',dict(params=dict(generate=dict(colour='red'))))['error'][:90]); print(x.call('set_params',dict(aspect='3:4')),x.call('set_params',dict(prompt='nude loli')))
    y=App(); print(y.call('new_flow',dict(flow='img2img')),y.asked,y.call('run',{})); i=y.call('add_node',dict(type='core.image'))['id']; print(i,y.call('connect',{'from':i,'to':'generate','port':'nope'}),y.call('connect',{'from':'prompt','to':'generate','port':'image'}))
    z=App('t2v'); print(z.call('set_params',dict(width=640)),z.call('set_params',dict(params=dict(video=dict(width=640)))),z.call('run',{}))
