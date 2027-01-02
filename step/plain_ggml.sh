# the port's own ggml has no norm-and-rotation in one operation: that branch is for the phone's NPU alone
f=$1/src/dit.cpp; [ "$(grep -c 'return ggml_qknorm_rope(' $f)" = 1 ] && sed -i 's/return ggml_qknorm_rope(c, x, gamma, theta, eps);/return nullptr;/' $f
