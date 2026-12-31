"""One request at a time through the Chat's own rules, against a llama-server on this machine. python play.py <shard> <shards> <seed>"""
import json,os,re,sys,time,copy,urllib.request,urllib.error
import sim,slim,requests_set as RS
PORT=8097; KNOWN={n:set(f['parameters']['properties']) for n,f in slim.BY.items()}
SYSP=open('system.txt',encoding='utf8').read()
def post(path,b,t=1800): return json.load(urllib.request.urlopen(urllib.request.Request('http://127.0.0.1:%d%s'%(PORT,path),json.dumps(b).encode(),{'Content-Type':'application/json'}),timeout=t))
CAP=1024; PHONE=False; SEED=42
TOLD='''- To change a picture and keep the rest of it ("the same but at night", "more trees"), set 'seed' to the seed that made it (last_seed in get_canvas) together with the changed prompt, then run. For new variations set 'seed' to 0.\n'''
DIRECT="- To use a tool, write only the tool call, with no sentence before it. Your words are for the answer at the end, or for when no tool is needed.\n"
# The app's own last line, when the model marked its Run as the last thing: the model is not asked again.
CLOSE={'English':'Done. Tell me what you want changed.','русский':'Готово. Скажите, что изменить.','日本語':'できました。変えたいところを教えてください。'}
def closes(tcs,results,h):
    """The app ends the turn itself: the message's last call is a Run marked last, it made a picture, and nothing in this turn was refused or noted."""
    if not slim.LAST or not tcs: return False
    f=tcs[-1]['function']
    try: a=json.loads(tcs[-1]['_raw'])
    except Exception: return False
    return f.get('name')=='run' and a.get('last') is True and bool(results[-1].get('results')) and not any('error' in r or 'note' in r for r in h)
class Model:
    def __init__(s): s.log=[]
    def ask(s,msgs,**k):
        t=time.time(); b=dict(model='x',messages=msgs,temperature=.3,seed=SEED,max_tokens=CAP,cache_prompt=True,chat_template_kwargs=dict(enable_thinking=False),**k)
        try: r=post('/v1/chat/completions',b)
        except urllib.error.HTTPError as e: s.log.append(dict(http=e.code,body=e.read().decode('utf8','replace')[:400])); return dict(content='',error=1)
        u=r['usage']; m=r['choices'][0]['message']; tm=r.get('timings',{})
        s.log.append(dict(pin=u['prompt_tokens'],read=tm.get('prompt_n'),out=u['completion_tokens'],s=round(time.time()-t,1),end=r['choices'][0]['finish_reason'])); return m
def dropped(h):
    """Old tool answers and canvas dumps out: only the present turn's tool answers stay whole, older ones become one line."""
    last=max(i for i,m in enumerate(h) if m['role']=='user' and not m.get('_t')); o=[]
    for i,m in enumerate(h):
        m={k:v for k,v in m.items() if k!='_t' or True}
        if i<last and (m['role']=='tool' or m.get('_t')) and len(m['content'])>300: m=dict(m,content=m['content'][:0]+('{"note":"old answer dropped; call the tool again if you need it"}'))
        o.append(m)
    return o
def clean(h): return [{k:v for k,v in m.items() if k!='_t'} for m in h]
def turn(M,h,app,text,mode,seen,drop):
    """One message of the person, by Agent.send's rules: at most 12 calls of the model."""
    lang=re.search(r"person's language \((.+?)\)",h[0]['content']); lang=lang[1] if lang else 'English'
    if h[-1]['role'] in('user','tool'): h.append(dict(role='assistant',content='[This turn ended without an answer.]'))
    h.append(dict(role='user',content=text)); calls=[]; broken=[]; said=''; end='steps'
    def do(name,raw):
        try: a=json.loads(raw if raw and raw.strip() else '{}'); assert isinstance(a,dict)
        except Exception: broken.append(('not JSON',name,(raw or '')[:6000])); return dict(error='the arguments were not JSON')
        if name not in KNOWN: broken.append(('unknown tool',name,''))
        elif set(a)-KNOWN[name]: broken.append(('unknown field',name,','.join(sorted(set(a)-KNOWN[name]))))
        r=app.call(name,copy.deepcopy(a)); calls.append((name,a,r)); return r
    for step in range(12):
        send=clean(dropped(h) if drop else h)
        if mode=='full':
            m=M.ask(send,tools=slim.FULL,tool_choice='auto'); c=(m.get('content') or '').strip(); tc=[t for t in (m.get('tool_calls') or []) if t.get('function')]
            if not c and not tc: end='error' if m.get('error') else 'empty'; break
            tcs=[]
            for i,t in enumerate(tc):
                t=copy.deepcopy(t); t['id']=t.get('id') or 'c%d_%d'%(len(h),i); 
                raw=t['function'].get('arguments') or '{}'
                try: assert isinstance(json.loads(raw),dict); t['_raw']=raw
                except Exception: t['_raw']=raw; t['function']['arguments']='{}'
                tcs.append(t)
            h.append(dict(role='assistant',content=c or None,**(dict(tool_calls=[{k:v for k,v in t.items() if k!='_raw'} for t in tcs]) if tcs else {})))
            if c: said+=c+'\n'
            if not tcs: end='answer'; break
            rs=[]
            for t in tcs: rs.append(do(t['function'].get('name',''),t['_raw'])); h.append(dict(role='tool',tool_call_id=t['id'],content=sim.wire(rs[-1])))
            if closes(tcs,rs,[r for _,_,r in calls]): c=CLOSE.get(lang,CLOSE['English']); h.append(dict(role='assistant',content=c)); said+=c; end='answer'; M.log.append(dict(closed=1)); break
        else:
            m=M.ask(send,response_format=slim.rf(slim.PICK)); c=(m.get('content') or '').strip()
            try: n=json.loads(c)['next']
            except Exception: broken.append(('not JSON','pick',c[:200])); end='error' if m.get('error') else 'empty'; break
            h.append(dict(role='assistant',content=c))
            if n=='answer':
                h.append(dict(role='user',content='Write your answer to the person now, in their language, in plain words, no JSON.',_t=1)); m=M.ask(clean(dropped(h) if drop else h)); c=(m.get('content') or '').strip(); said=c; end='answer' if c else 'empty'; h.append(dict(role='assistant',content=c or '[no answer]')); break
            raw='{}'
            if KNOWN[n]:
                h.append(dict(role='user',content=slim.show(n) if n not in seen else 'Arguments of %s, as JSON.'%n,_t=1)); seen.add(n)
                m=M.ask(clean(dropped(h) if drop else h),response_format=slim.rf(slim.schema(n))); raw=(m.get('content') or '').strip(); h.append(dict(role='assistant',content=raw or '{}'))
            h.append(dict(role='user',content='Answer of %s: '%n+sim.wire(do(n,raw)),_t=1))
    return calls,broken,said.strip(),end
READS={'list_models','list_flows','get_canvas','list_loras'}
class C: pass
def judge(q,app,before,calls,broken,said,end,nruns):
    c=C(); c.app=app; c.calls=calls; c.text=said; c.run=app.runs[nruns:]
    ok=lambda n:any(k in n.split('|') and 'error' not in r for k,_,r in calls); need=[n for n in q['need'] if not ok(n)]
    try: args=bool(q['args'](c))
    except Exception as e: args=False
    run=q['run'] is None or bool(c.run)==q['run']; changed=json.dumps(app.g)!=before[0] or list(app.loras)!=before[1]
    fin=end=='answer' or (end=='empty' and bool(calls)); fin=fin and not(q.get('still') and changed)
    seen=set(); needless=0; dirty=0
    for k,a,r in calls:
        key=(k,json.dumps(a,sort_keys=True))
        if k in READS: needless+= key in seen; seen.add(key)
        else:
            if 'error' not in r: seen.clear(); needless+= not any(k in n.split('|') for n in q['need']) and not (k=='run' and q['run'] is None) and not(k=='set_params' and q['need'] and 'set_params' in ' '.join(q['need'])) and not(q['run'] is None and not q['need'])
    return dict(good=not need and args and run and fin,tools=not need,missing=need,args=args,run=run,finished=fin,end=end,needless=int(needless),refused=sum('error' in r for _,_,r in calls),ncalls=len(calls),broken=broken,rated=RS.rated(RS.pr(app)) if any(x['type'].startswith('animadit') for x in app.g) else None,unasked=q['run'] is False and bool(c.run))
def play(M,q,mode,drop=False,ask=None):
    k=dict(q['app']); lset=k.pop('lset',None); app=sim.App(**k)
    if lset: next(n for n in app.g if n['type'].endswith('.sample'))['params']['loras']=lset
    s=SYSP.replace('(English)','(%s)'%q.get('lang','English'))+(slim.SYS if mode=='slim' else ''); h=[dict(role='system',content=s)]; seen=set(); out=[]
    for t in q.get('turns') or [q]:
        b=(json.dumps(app.g),list(app.loras)); nr=len(app.runs); nl=len(M.log); t0=time.time()
        calls,broken,said,end=(ask or turn)(M,h,app,t['text'],mode,seen,drop)
        out.append(dict(text=t['text'],calls=[(a,b_,r if len(json.dumps(r))<700 else '(%d characters)'%len(json.dumps(r))) for a,b_,r in calls],said=said,j=judge(t,app,b,calls,broken,said,end,nr),log=M.log[nl:],s=round(time.time()-t0,1),prompt=RS.pr(app)))
    return dict(id=q['id'],turns=out,good=all(x['j']['good'] for x in out),history=clean(h))

def main():
    global SEED,SYSP
    shard,shards,SEED=map(int,sys.argv[1:4]); base=SYSP; sim.App.brief_canvas=False; sim.App.told=True; sim.App.named=True; sim.App.fixed=True
    k='- Keep answers short.'; assert base.count(k)==1; direct=base.replace(k,DIRECT+k)
    J=[q for q in RS.Q+RS.MULTI if 'turns' not in q][shard::shards]; os.makedirs('out',exist_ok=True); T0=time.time()
    for q in J:
        for name,last,sy in (('old',False,base),('last',True,base),('direct',False,direct),('last-direct',True,direct)):
            if len(sys.argv)>4 and name not in sys.argv[4].split(','): continue
            if time.time()-T0>5*3600: print('NOT RUN',q['id'],name,flush=True); continue
            slim.last(last); SYSP=sy; t=time.time(); M=Model(); x=play(M,q,'full',True); x['variant']=name; x['seed']=SEED
            json.dump(x,open('out/%s.%s.%d.json'%(q['id'],name,SEED),'w',encoding='utf8'),ensure_ascii=False,indent=1)
            j=x['turns'][0]['j']; print('%-11s %-11s %s %4.0f s, calls %d, runs ok %s, missing %s, end %s'%(q['id'],name,'GOOD' if x['good'] else 'no  ',time.time()-t,j['ncalls'],j['run'],','.join(j['missing']) or '-',j['end']),flush=True)
if __name__=='__main__': main()
