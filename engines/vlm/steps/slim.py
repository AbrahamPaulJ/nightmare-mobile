import json
FIXED=True; LAST=False
FULL=json.load(open('tools.json',encoding='utf8')); BY={t['function']['name']:t['function'] for t in FULL}
def last(on):
    """The run tool with the argument that says whether it is the last thing to do, or without."""
    global LAST
    LAST=on; BY['run']['parameters']['properties']=dict(last=dict(type='boolean',description='true: this run finishes what the person asked for; the app shows the picture and the turn ends. false: something is left to do after it, such as another picture, an upscale, saving, or a question to answer')) if on else {}
LINE=dict(list_models='installed models with their recommended settings',list_flows='flows that can be opened, and saved ones',get_canvas='the flow on the canvas: nodes, values, options',new_flow='open another flow (txt2img, img2img, upscale, t2v, i2v, saved:<name> ...)',
set_params='change the flow: model, prompt, size, steps, seed, LoRAs, any node setting, place a picture',add_node='add a node',connect='wire two nodes',disconnect='remove a wire',remove_node='delete a node',save_flow='save the flow',run='press Run and wait for the picture or video',
list_loras='LoRAs on the phone and their trigger words',search_loras='search LoRAs online',download_lora='download a LoRA that was found',delete_lora='delete a LoRA file',civitai_settings='what people use with a checkpoint')
assert list(LINE)==list(BY)
SYS='\n\nYour tools:\n'+'\n'.join('- %s: %s'%x for x in LINE.items())+'\n\nEach time, answer with JSON that names the next step: {"next":"<tool>"} to use a tool, or {"next":"answer"} when the work is done, or when you must ask or tell the person something. After a tool is named you are asked for its arguments.'
PICK=dict(type='object',properties=dict(next=dict(type='string',enum=list(LINE)+['answer'])),required=['next'],additionalProperties=False)
def schema(n):
    p=json.loads(json.dumps(BY[n]['parameters'])); p['additionalProperties']=False
    def fix(o):
        if isinstance(o,dict):
            o.pop('description',None) if o.get('type') in('string','integer','number','object') and 'type' in o else None
            for v in o.values(): fix(v)
    fix(p.get('properties',{})); return p
def show(n): f=BY[n]; return '%s: %s\nArguments (JSON schema): %s\nWrite its arguments as JSON.'%(n,f['description'],json.dumps(f['parameters'],ensure_ascii=False,separators=(',',':')))
def rf(s): return dict(type='json_schema',json_schema=dict(name='x',strict=True,schema=s))
