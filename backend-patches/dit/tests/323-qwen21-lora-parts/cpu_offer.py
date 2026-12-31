# test only: the CPU backend offers the plain and SwiGLU forms of GGML_OP_MUL_MAT_EX, so the fused graph is built and run (cpu_ref.py of dit/240 first)
import re
p="ggml/src/ggml-cpu/ggml-cpu.cpp"; s=open(p).read()
s,n=re.subn(r'        case GGML_OP_MUL_MAT_EX:[^\n]*\n',"        case GGML_OP_MUL_MAT_EX: { const int a = ggml_get_op_params_i32(op, 4), n = ggml_get_op_params_i32(op, 0); return (a == GGML_MUL_MAT_EX_SWIGLU && n == 0) || (a == GGML_MUL_MAT_EX_NONE && op->src[9] == nullptr); }\n",s,count=1); assert n==1
open(p,"w").write(s)
