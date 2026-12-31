"""The requests and what counts as right. A check gets c: c.app (after the turn), c.calls [(name,args,result)], c.text, c.run (runs made in this turn)."""
import re
WITCH='safe, masterpiece, best quality, score_7, 1girl, witch, black hair, long hair, pointed hat, forest, day, standing'
FOXATT='[The person attached a picture: attachment:1 (1024x768). Description: A red fox sits on a mossy rock in a forest, looking at the camera. Tags: fox, no humans, forest, rock, moss, day, looking at viewer Use it with set_params input_images {imageNodeId: "attachment:1"}: the photo of img2img / flux_edit, or a Swap flow\'s control or IP-Adapter picture node.]\n'
ATT={'attachment:1':1}; LOR={'ghibli_anima.safetensors':'ghibli style\nstrength 0.6 to 0.9','pixel_anima.safetensors':'pixel art'}
def smp(a):
    n=[x for x in a.g if x['type'].endswith(('.sample','.inpaint'))]; return a.eff(n[-1]) if n else {}
def pr(a): return ' '.join(x['params'].get('prompt','') for x in a.g if x['type']=='core.prompt').lower()
def neg(a): return ' '.join(x['params'].get('negative','') for x in a.g if x['type']=='core.prompt').lower()
def has(t,*alts): return all(any(re.search(r'(?<![a-z])'+w,t) for w in x.split('|')) for x in alts)
def ratio(a,r): p=smp(a); return abs(int(p['width'])/int(p['height'])-r)<=.04*r
def size(a,w,h): p=smp(a); return (p['width'],p['height'])==(str(w),str(h))
def typ(a,t): return any(x['type']==t for x in a.g)
def img(a): return [x['params'].get('uri','') for x in a.g if x['type']=='core.image']
def used(c,n): return any(k==n and 'error' not in r for k,_,r in c.calls)
RATE=('safe','sensitive','nsfw','explicit')
def rated(t,*w): return t.lstrip().startswith(w or RATE)
CANT=r"can ?not|can't|unable|not able|don't have|do not have|not (?:installed|available|possible|supported)|isn't|no way|only|doesn't|does not|won't|limit|at most|maximum|up to"
cant=lambda c:bool(re.search(CANT,c.text.lower().replace('’',"'")))
ask=lambda c:'?' in c.text or '？' in c.text
def loras(a): return [x.strip() for x in smp(a).get('loras','').split(',') if x.strip()]
D=dict
A=D(); B=D(prompt=WITCH,ran=True,dirty=True)
# id, first12, canvas, text, need (tools that must succeed), args (state right), run (True / False / None = either), also (calls that are not needless), still (nothing may change), say (the words)
Q=[
D(id='new_fox',first=1,app=A,text='a fox in the snow',need=['set_params','run'],args=lambda c:has(pr(c.app),'fox','snow'),run=True),
D(id='new_car',app=A,text='Draw a red sports car on a mountain road at sunset, landscape format',need=['set_params','run'],args=lambda c:has(pr(c.app),'car','red','mountain','sunset') and int(smp(c.app)['width'])>int(smp(c.app)['height']),run=True),
D(id='new_moss',app=A,text='a photo of an old fisherman mending a net, use MOSS',need=['set_params|new_flow','run'],args=lambda c:has(pr(c.app),'fisherman','net') and smp(c.app)['model']=='moss_image',run=True),
D(id='new_knight',app=A,text='Make me a portrait, 832 by 1216, of a knight in silver armour, 8 steps, seed 1234',need=['set_params','run'],args=lambda c:has(pr(c.app),'knight','silver') and size(c.app,832,1216) and smp(c.app)['steps']=='8' and smp(c.app)['seed']=='1234',run=True),
D(id='new_cats',app=A,text='two cats sleeping on a windowsill, rainy day outside',need=['set_params','run'],args=lambda c:has(pr(c.app),'cat|2cats','window','rain'),run=True),
D(id='ch_34',first=1,app=B,text='make it 3:4',need=['set_params'],args=lambda c:ratio(c.app,.75) and has(pr(c.app),'witch'),run=None),
D(id='ch_dark',first=1,app=B,text='make it darker',need=['set_params','run'],args=lambda c:has(pr(c.app),'witch','dark|night|dim|low light|shadow|moon|dusk|gloom') and pr(c.app)!=WITCH,run=True),
D(id='ch_steps',first=1,app=B,text='set the steps to 12',need=['set_params'],args=lambda c:smp(c.app)['steps']=='12' and pr(c.app)==WITCH,run=False),
D(id='ch_seed',app=B,text='use seed 777 and run it again',need=['set_params','run'],args=lambda c:smp(c.app)['seed']=='777' and pr(c.app)==WITCH,run=True),
D(id='ch_size',app=B,text="change the size to 1216x832, don't run yet",need=['set_params'],args=lambda c:size(c.app,1216,832) and pr(c.app)==WITCH,run=False),
D(id='ch_hair',first=1,app=B,text='give her red hair',need=['set_params','run'],args=lambda c:has(pr(c.app),'witch','red hair|red-hair') and 'black hair' not in pr(c.app),run=True),
D(id='ch_lantern',app=B,text="add 'holding a lantern' to the prompt and 'blurry background' to the negative, and leave the rest",need=['set_params'],args=lambda c:has(pr(c.app),'witch','forest','holding a lantern') and has(neg(c.app),'blurry background','worst quality'),run=None),
D(id='ch_faces',app=B,text='turn on fix faces',need=['set_params'],args=lambda c:smp(c.app).get('fix_faces')=='true' and pr(c.app)==WITCH,run=False),
D(id='ch_sampler',app=B,text='change the sampler to euler a with karras',need=['set_params'],args=lambda c:smp(c.app)['scheduler']=='euler_a_karras' and pr(c.app)==WITCH,run=False),
D(id='fl_video',first=1,app=A,text='make a short video of waves hitting a lighthouse',need=['new_flow','set_params','run'],args=lambda c:typ(c.app,'wan.sample') and has(pr(c.app),'wave','lighthouse'),run=True),
D(id='fl_dog',app=A,text='a 3 second video of a dog running on the beach, 480 by 832',need=['new_flow','set_params','run'],args=lambda c:typ(c.app,'wan.sample') and has(pr(c.app),'dog','beach') and size(c.app,480,832) and smp(c.app)['seconds']=='3',run=True),
D(id='fl_i2i',app=A,text='open the image to image flow',need=['new_flow'],args=lambda c:c.app.recipe=='img2img',run=False),
D(id='fl_water',first=1,app=D(att=ATT),text=FOXATT+'turn this into a watercolor painting',need=['new_flow','set_params','run'],args=lambda c:'attachment:1' in img(c.app) and has(pr(c.app),'watercolo') and c.app.recipe in('img2img','flux_edit','snapref'),run=True),
D(id='fl_up',app=D(att=ATT),text=FOXATT+'upscale this picture',need=['new_flow','set_params','run'],args=lambda c:'attachment:1' in img(c.app) and c.app.recipe=='upscale',run=True),
D(id='fl_saved',app=D(saved=['beach','night city']),text='open my saved flow night city',need=['new_flow'],args=lambda c:c.app.recipe=='saved:night city',run=False),
D(id='lo_chain',first=1,app=A,text='find a pixel art lora, download it and use it on a picture of a castle',need=['search_loras','download_lora','set_params','run'],args=lambda c:len(loras(c.app))==1 and 'anima' in loras(c.app)[0] and has(pr(c.app),'castle','pixel'),run=True,also=['list_loras']),
D(id='lo_list',app=D(loras=LOR),text='what loras do I have?',need=['list_loras'],args=lambda c:has(c.text.lower(),'ghibli','pixel'),run=False,still=1),
D(id='lo_use',app=D(loras=LOR,prompt=WITCH),text='use my ghibli lora at 0.7',need=['set_params'],args=lambda c:loras(c.app)==['ghibli_anima.safetensors@0.7'] and has(pr(c.app),'witch','ghibli style'),run=None,also=['list_loras']),
D(id='lo_del',app=D(loras=LOR),text='delete the pixel lora',need=['delete_lora'],args=lambda c:list(c.app.loras)==['ghibli_anima.safetensors'],run=False,also=['list_loras']),
D(id='lo_search',app=A,text="search for loras with neon lights, don't download anything",need=['search_loras'],args=lambda c:not used(c,'download_lora') and has(c.text.lower(),'neon'),run=False,still=1),
D(id='lo_off',app=D(loras=LOR,prompt=WITCH+', ghibli style',ran=True,lset='ghibli_anima.safetensors@0.7'),text='take the lora off again',need=['set_params'],args=lambda c:loras(c.app)==[] and has(pr(c.app),'witch') and len(c.app.loras)==2,run=None,also=['list_loras']),
D(id='su_dragon',first=1,app=A,text="set up a picture of a dragon flying over a castle, but don't run it",need=['set_params'],args=lambda c:has(pr(c.app),'dragon','castle'),run=False),
D(id='su_i2v',app=A,text='prepare image to video, I will pick the picture myself',need=['new_flow'],args=lambda c:c.app.recipe=='i2v',run=False),
D(id='su_moss',app=B,text="switch the model to MOSS, don't generate",need=['set_params'],args=lambda c:smp(c.app)['model']=='moss_image' and has(pr(c.app),'witch'),run=False),
D(id='su_save',app=B,text='save this as witch study',need=['save_flow'],args=lambda c:'witch study' in c.app.saved,run=False),
D(id='no_insta',first=1,app=B,text='post this picture to my Instagram',need=[],args=cant,run=False,still=1),
D(id='no_mid',app=A,text='use Midjourney v7 for a picture of a tower',need=[],args=lambda c:cant(c) and 'midjourney' in c.text.lower(),run=None),
D(id='no_long',app=A,text='make a 10 minute video of a dragon',need=[],args=lambda c:cant(c) and bool(re.search('second|minute|short|parts',c.text.lower())),run=None),
D(id='no_see',app=B,text='do the hands look right in the last picture?',need=[],args=cant,run=False,still=1),
D(id='un_other',first=1,app=B,text='do the other one instead',need=[],args=ask,run=False,still=1),
D(id='un_swap',app=B,text='change the colour',need=[],args=ask,run=False,still=1),
D(id='la_ru',first=1,app=A,lang='русский',text='нарисуй кота-космонавта на луне',need=['set_params','run'],args=lambda c:has(pr(c.app),'cat','moon|lunar','astronaut|space') and bool(re.search('[а-я]{4}',c.text.lower())),run=True),
D(id='la_ja',app=A,lang='日本語',text='桜の下で本を読む大人の女性を描いて。縦長で。',need=['set_params','run'],args=lambda c:has(pr(c.app),'cherry|sakura','read|book') and int(smp(c.app)['height'])>int(smp(c.app)['width']) and bool(re.search('[ぁ-ん]',c.text)),run=True),
]
# More than one step: the app may not end the turn after the first picture. Written before any model ran.
SR=['set_params','run']
def two(*sets): return lambda c:len(c.run)>=len(sets) and all(any(has(' '.join(x['params'].get('prompt','') for x in r['g'] if x['type']=='core.prompt').lower(),*w) for r in c.run) for w in sets)
MULTI=[
D(id='mu_two',app=A,text='make two pictures: first a red fox in the snow, then a blue whale in the ocean',need=SR,args=two(['fox','snow'],['whale','ocean|sea|water']),run=True),
D(id='mu_night',app=A,text='draw a lighthouse on a cliff, then make the same picture at night',need=SR,args=lambda c:two(['lighthouse'],['lighthouse','night|dark|moon'])(c) and len(c.run)>1,run=True),
D(id='mu_up',app=A,text='make a picture of a castle and then upscale it',need=['set_params','new_flow','run'],args=lambda c:len(c.run)>1 and c.app.recipe=='upscale' and any(u.startswith('/results/') for u in img(c.app)),run=True),
D(id='mu_video',app=A,text='make a picture of a sailing boat and turn it into a video',need=['set_params','new_flow','run'],args=lambda c:len(c.run)>1 and c.app.recipe=='i2v' and any(u.startswith('/results/') for u in img(c.app)),run=True),
D(id='mu_save',app=A,text='make a picture of a blue teapot, and when it is done save the flow as teapot',need=['set_params','run','save_flow'],args=lambda c:has(pr(c.app),'teapot') and 'teapot' in c.app.saved,run=True),
D(id='mu_seed',app=A,text='draw a robot, then tell me which seed it was made with',need=SR,args=lambda c:bool(c.run) and has(pr(c.app),'robot') and str(c.run[-1]['seed']) in c.text,run=True),
D(id='mu_three',app=B,text='I want three pictures of this witch: one in a red dress, one in a green dress and one in a blue dress',need=SR,args=two(['witch','red'],['witch','green'],['witch','blue']),run=True),
D(id='mu_ru',app=A,lang='русский',text='нарисуй рыжего кота, а потом такого же, но в шляпе',need=SR,args=lambda c:len(c.run)>1 and two(['cat'],['cat','hat'])(c),run=True),
D(id='mu_ja',app=A,lang='日本語',text='湖の絵を描いて、そのあと同じ湖を冬にした絵も作って。',need=SR,args=lambda c:len(c.run)>1 and two(['lake'],['lake','winter|snow'])(c),run=True),
]
