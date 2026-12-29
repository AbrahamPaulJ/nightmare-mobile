// dit/304, on a PC: every fp16 maximum the fast way takes (normal, finite) against every fp16 weight up to it, 503 million pairs. The whole-number byte must be
// the old formula's wherever the weight is not sent to it. CONTROL sends none: some must then differ.
#include <stdio.h>
#ifdef CONTROL
#define NEAR 0u
#else
#define NEAR CV_I8_NEAR
#endif
#include <stdint.h>
#include <math.h>
static float f(uint32_t b){int e=b>>10,m=b&1023;return e?ldexpf(1024+m,e-25):ldexpf(m,-24);}
int main(){static float F[31744];for(int i=0;i<31744;i++)F[i]=f(i);unsigned long long n=0,amb=0,bad=0;uint32_t kmax=0;
#pragma omp parallel for reduction(+:n,amb,bad) reduction(max:kmax) schedule(dynamic,64)
for(uint32_t b=1024;b<31744;b++){float inv=127.0f/F[b];int E=b>>10;uint32_t K=(uint32_t)(ldexpf(inv,E-2)+0.5f);if(K>kmax)kmax=K;
 for(uint32_t w=0;w<=b;w++){float v=F[w]*inv;int q=(int)(v+0.5f);int e=w>>10,m=w&1023;if(e)m|=1024;else e=1;
  uint32_t y=((uint32_t)m*K)>>(E-e);uint32_t r=y+(1u<<22);int p=r>>23;n++;
  if(NEAR&&((r+NEAR)&0x7fffff)<2*NEAR)amb++;else if(p!=q)bad++;}}
printf("pairs %llu, to the old loop %.4f %%, wrong %llu, largest K %u (under 2^20 = %u)\n",n,100.0*amb/n,bad,kmax,1u<<20);return bad!=0;}
