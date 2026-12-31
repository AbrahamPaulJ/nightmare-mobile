"""The next word's scores at fixed places of fixed conversations: python score.py <port> <out.json> [part parts]. The same places for every engine, so nothing here is luck."""
import json,sys,time,hashlib,urllib.request
port,out=sys.argv[1:3]; part,parts=map(int,sys.argv[3:5]) if len(sys.argv)>4 else (0,1)
P=json.load(open('positions.json',encoding='utf8')); T=json.load(open('tools.json',encoding='utf8')); T=T if isinstance(T,list) else T['tools']
def post(p,b): return json.load(urllib.request.urlopen(urllib.request.Request('http://127.0.0.1:%s%s'%(port,p),json.dumps(b).encode(),{'Content-Type':'application/json'}),timeout=1800))
R=[]; t0=time.time()
for n,c in enumerate(P[part::parts]):
    for k,m in enumerate(c['h']):
        if m['role']!='assistant': continue
        p=post('/apply-template',dict(messages=c['h'][:k],tools=T,tool_choice='auto',chat_template_kwargs=dict(enable_thinking=False)))['prompt']
        for where,q in [('start',p)]+([('after',p+m['content'])] if m.get('content') else []):
            t=time.time(); r=post('/completion',dict(prompt=q,n_predict=1,temperature=0,n_probs=60,cache_prompt=True))
            x=r['completion_probabilities'][0]['top_logprobs']
            R.append(dict(id=c['id'],k=k,where=where,sha=hashlib.sha256(q.encode()).hexdigest()[:16],did=bool(m.get('tool_calls')),top=[(y['id'],y['token'],round(y['logprob'],4)) for y in x],read=r['timings'].get('prompt_n'),s=round(time.time()-t,2)))
    json.dump(R,open(out,'w',encoding='utf8'),ensure_ascii=False); print(c['id'],len(R),'places, %.0f s'%(time.time()-t0),flush=True)
print('SCORED',len(R))
