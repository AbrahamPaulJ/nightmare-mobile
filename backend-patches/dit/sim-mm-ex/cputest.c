// CPU reference of ggml_mul_mat_ex against the composed graph (Q4_0 weight, two LoRAs, a bias).
#include "ggml.h"
#include "ggml-cpu.h"
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
static float rnd(void){return rand()/(float)RAND_MAX*2-1;}
int main(void){
  const int K=256,N=192,M=70; int R[2]={128,20}; float sc[2]={1.0f,0.35f};
  struct ggml_init_params ip={64<<20,NULL,false}; struct ggml_context*c=ggml_init(ip);
  float*wf=malloc(K*N*4); for(int i=0;i<K*N;i++)wf[i]=rnd();
  struct ggml_tensor*w=ggml_new_tensor_2d(c,GGML_TYPE_Q4_0,K,N); ggml_quantize_chunk(GGML_TYPE_Q4_0,wf,w->data,0,N,K,NULL);
  struct ggml_tensor*x=ggml_new_tensor_2d(c,GGML_TYPE_F32,K,M); for(int i=0;i<K*M;i++)((float*)x->data)[i]=rnd();
  struct ggml_tensor*b=ggml_new_tensor_1d(c,GGML_TYPE_F32,N); for(int i=0;i<N;i++)((float*)b->data)[i]=rnd();
  struct ggml_tensor*d[2],*u[2];
  for(int l=0;l<2;l++){ d[l]=ggml_new_tensor_2d(c,GGML_TYPE_F32,K,R[l]);u[l]=ggml_new_tensor_2d(c,GGML_TYPE_F32,R[l],N);
    for(int i=0;i<K*R[l];i++)((float*)d[l]->data)[i]=rnd()*.1f; for(int i=0;i<N*R[l];i++)((float*)u[l]->data)[i]=rnd()*.1f;}
  struct ggml_tensor*e=ggml_mul_mat_ex(c,w,x,b,2,d,u,sc,GGML_MUL_MAT_EX_NONE);
  struct ggml_tensor*ea=ggml_mul_mat_ex(c,w,x,NULL,2,d,u,sc,GGML_MUL_MAT_EX_SITU);
  // composed with the same dequantized weight, so only the sum order differs
  struct ggml_tensor*wd=ggml_new_tensor_2d(c,GGML_TYPE_F32,K,N); ggml_get_type_traits(GGML_TYPE_Q4_0)->to_float(w->data,wd->data,K*N);
  struct ggml_tensor*o=ggml_add(c,ggml_mul_mat(c,wd,x),b);
  for(int l=0;l<2;l++)o=ggml_add(c,o,ggml_mul_mat(c,u[l],ggml_scale(c,ggml_mul_mat(c,d[l],x),getenv("BAD")?1.0f:sc[l])));
  struct ggml_tensor*nb=ggml_sub(c,o,b); struct ggml_tensor*oa=ggml_situ(c,nb,true,4.f,25.f);
  struct ggml_cgraph*g=ggml_new_graph(c); ggml_build_forward_expand(g,e);ggml_build_forward_expand(g,ea);ggml_build_forward_expand(g,oa);ggml_build_forward_expand(g,o);
  ggml_graph_compute_with_ctx(c,g,3);
  double mx=0,rm=0; for(int i=0;i<N*M;i++){double q=fabs(((float*)e->data)[i]-((float*)o->data)[i]);if(q>mx)mx=q;rm=fmax(rm,fabs(((float*)o->data)[i]));}
  double ma=0,ra=0; for(int i=0;i<N/2*M;i++){ma=fmax(ma,fabs(((float*)ea->data)[i]-((float*)oa->data)[i]));ra=fmax(ra,fabs(((float*)oa->data)[i]));}
  printf("situ: max abs %.3g of max %.3g\n",ma,ra); if(ma>1e-3*ra)mx=1e9;
  printf("max abs %.3g of max %.3g -> %s\n",mx,rm,mx<1e-3*rm?"SAME":"DIFFERENT"); return mx<1e-3*rm?0:1;}
