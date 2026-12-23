// Is MiniMax H3 Image a model this engine knows? Its file has no audio tensor, and without dit/100 the loader answers VERSION_COUNT: no launch.
#include "model_loader.h"
#include <cstdio>
#include <fstream>
#include <string>
int main(int c,char**v){ int bad=0; const char* names[]={"video_patch_proj.weight","condition_proj.weight","token_refiner.blocks.0.attn.q.weight","final_layer.video_out.weight","blocks.0.attn.q.weight","audio_patch_proj.weight"};
 for(int audio=0;audio<2;audio++){ std::string h="{"; int n=5+audio; for(int i=0;i<n;i++){h+=(i?",":"")+std::string("\"")+names[i]+"\":{\"dtype\":\"F16\",\"shape\":[4,4],\"data_offsets\":["+std::to_string(i*32)+","+std::to_string(i*32+32)+"]}";} h+="}"; while(h.size()%8)h+=" ";
  std::string p=std::string(v[1])+"/h3.safetensors"; {std::ofstream f(p,std::ios::binary); uint64_t s=h.size(); f.write((char*)&s,8); f<<h; std::string z(n*32,'\0'); f<<z;}
  ModelLoader m; bool ok=m.init_from_file(p,"model.diffusion_model."); int ver=m.get_sd_version(); bool known=ok&&ver!=VERSION_COUNT; bad+=!known; printf("%s: %s\n",audio?"H3 video":"H3 image",known?"known":"UNKNOWN"); }
 return bad!=0; }
