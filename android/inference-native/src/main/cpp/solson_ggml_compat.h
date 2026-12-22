#ifndef SOLSON_GGML_COMPAT_H
#define SOLSON_GGML_COMPAT_H

/*
 * Compatibility shim for building stable-diffusion.cpp against llama.cpp b13267's ggml.
 * llama.cpp b13267 replaced ggml_mul_mat_set_prec() and ggml_flash_attn_ext_set_prec()
 * with the unified ggml_prec_set_acc() API (ggml.c:3312 handles GGML_OP_MUL_MAT,
 * GGML_OP_MUL_MAT_ID, and GGML_OP_FLASH_ATTN_EXT identically).
 *
 * Injected strictly into the `stable-diffusion` CMake target via `-include`
 * so pinned upstream source trees remain untouched.
 */
#include "ggml.h"

#ifdef __cplusplus
extern "C" {
#endif

static inline void ggml_mul_mat_set_prec(struct ggml_tensor * a, enum ggml_prec prec) {
    (void) ggml_prec_set_acc(a, prec);
}

static inline void ggml_flash_attn_ext_set_prec(struct ggml_tensor * a, enum ggml_prec prec) {
    (void) ggml_prec_set_acc(a, prec);
}

#ifdef __cplusplus
}
#endif

#endif /* SOLSON_GGML_COMPAT_H */
