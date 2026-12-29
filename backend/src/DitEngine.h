#ifndef DITENGINE_H
#define DITENGINE_H

// Stable C ABI between stable_diffusion_core and libdit_engine.so.
//
// The engine carries stable-diffusion.cpp plus the ggml Hexagon backend, which
// only build for HTP v73+ and want a newer -march than the core. Keeping them
// in a separate shared object lets the core stay buildable for every device we
// support and lets the engine ship next to the models it needs, loaded with
// dlopen from the runtime directory (the same place the QNN libraries and
// their FastRPC skels already live).
//
// Both sides must agree on DIT_ENGINE_ABI_VERSION: the core refuses an engine
// that reports a different one instead of calling through mismatched structs.

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Nightmare's engine: upstream's ABI 5 (Qwen Image 2.1, v3.0.0-alpha.3) plus
// our LoRA fields below. Numbered 1xx so it can never collide with an upstream
// ABI -- our old LoRA engine ALSO called itself 5 while upstream's 5 is a
// different struct, and a matching number over mismatched structs is exactly
// the failure this constant exists to refuse.
//
// 106: Wan 2.2 TI2V video -- DIT_MODEL_WAN, the umT5 / tiny-decoder / mmap
// context fields and generate_video(), all appended so 105's layout is a
// prefix of 106's.
//
// 107: Wan 2.2 Fun Control -- control video frames and a reference image
// appended to dit_video_params (106's layout is a prefix of 107's).
//
// 108: dit_gen_params.scheduler (Karras, Exponential, ...) appended (107's
// layout is a prefix of 108's).
//
// 110: MiniMax-H3 video with audio -- dit_ctx_params.audio_vae_path and
// dit_video_params.on_audio appended (108's layout is a prefix of 110's). 109
// is skipped: the shelved FlashVSR branch used it.
//
// 112: a control picture for Anima (depth), its strength and end, and the
// inpaint mask's end, appended to dit_gen_params (111's layout is a prefix of
// 112's).
//
// 113: a MiniMax-H3 clip can leave its last latents in a file and go on from
// another's, appended to dit_video_params (112's layout is a prefix of 113's,
// and nothing else moved). Since then the engine also answers a request for
// DIT_ENGINE_ABI_OLDEST and reads nothing newer than what was asked for, and
// the core asks for it when the engine is too old for its own: an app and an
// engine one step apart still work, without the new part.
//
// 114: Anima's two small control nets (a pose from a picture of the body, and
// the scene around a hole), appended to dit_gen_params (112's layout is a
// prefix of 114's).
#define DIT_ENGINE_ABI_VERSION 114
#define DIT_ENGINE_ABI_OLDEST 112

// Name of the single symbol the core resolves after dlopen.
#define DIT_ENGINE_ENTRY_SYMBOL "dit_engine_get_api"

typedef struct dit_ctx dit_ctx;

typedef enum {
  DIT_MODEL_Z_IMAGE = 0,
  DIT_MODEL_FLUX2_KLEIN = 1,
  DIT_MODEL_QWEN_IMAGE_2_1 = 2,
  // Wan 2.2 TI2V 5B: text or a start image to video, through generate_video.
  DIT_MODEL_WAN = 3,
} dit_model_kind;

typedef struct {
  dit_model_kind kind;
  // Weight files. llm_vision_path is only required for native image editing
  // with a vision-language text encoder (currently Qwen Image 2.1).
  const char *diffusion_model_path;
  const char *llm_path;
  const char *llm_vision_path;
  const char *vae_path;
  // ggml device spec, e.g. "HTP0" for the Hexagon NPU or "CPU".
  const char *backend;
  // Where to keep model parameters, e.g. "te=disk" to stream the text encoder
  // instead of holding it resident. Empty or NULL leaves the engine default.
  const char *params_backend;
  int n_threads;
  bool flash_attn;
  bool vae_conv_direct;
  // How a LoRA is applied: 0 = let the engine decide, 1 = merge into the
  // weights at load, 2 = keep the branches and apply them each pass. Matches
  // stable-diffusion.cpp's lora_apply_mode_t; 0 leaves its own default. A
  // CONTEXT param because sd_ctx_params_t takes it there.
  int lora_apply_mode;
  // --- ABI 106 ---
  // Wan's text encoder is umT5, not an LLM: llm_path may then be NULL.
  const char *t5xxl_path;
  // A tiny decoder (TAEHV for Wan) used INSTEAD of the full VAE: vae_path may
  // then be NULL.
  const char *taesd_path;
  // Memory-map weight files, so a CPU-resident text encoder stays reclaimable
  // page cache instead of a pinned copy.
  bool enable_mmap;
  // Flash attention in the DiT only (flash_attn above sets every module).
  bool diffusion_flash_attn;
  // --- ABI 110 ---
  // An audio VAE for models that generate sound with the picture (MiniMax-H3);
  // NULL for none.
  const char *audio_vae_path;
} dit_ctx_params;

typedef struct {
  const char *prompt;
  const char *negative_prompt;
  int width;
  int height;
  int steps;
  float cfg_scale;
  // Distilled guidance for models that expose a guidance embedding. Other
  // architectures ignore it; this is not the same knob as cfg_scale.
  float guidance;
  int64_t seed;
  const char *sample_method;
  // img2img: RGB8, init_width * init_height * 3 bytes, NULL for txt2img.
  const uint8_t *init_image_rgb;
  int init_width;
  int init_height;
  float denoise_strength;
  // inpaint: single-channel mask, mask_width * mask_height bytes. White
  // pixels are regenerated and black pixels retain the init image. NULL for
  // plain txt2img/img2img.
  const uint8_t *mask_image;
  int mask_width;
  int mask_height;
  // Native DiT edit conditioning. Unlike init_image_rgb these images remain
  // clean reference latents and do not shorten the sampling schedule. Any
  // count is accepted; each one lengthens the DiT sequence.
  const uint8_t *const *reference_images_rgb;
  const int *reference_widths;
  const int *reference_heights;
  int reference_image_count;
  // VAE tiling for resolutions whose full decode does not fit; 0 disables.
  int vae_tile_size;
  float vae_tile_overlap;
  // LoRAs applied to THIS generation: .safetensors adapters, each with its own
  // multiplier; lora_multipliers may be NULL (1.0 for all). Zero count is "no
  // LoRAs". Per generation because sd_img_gen_params_t takes them there.
  const char *const *lora_paths;
  const float *lora_multipliers;
  int lora_count;
  // --- ABI 108 ---
  // stable-diffusion.cpp's schedule by name ("karras", "exponential", ...);
  // NULL or "" keeps the model's own.
  const char *scheduler;
  // --- ABI 112 ---
  // Anima depth control: RGB8, near is bright, exactly width x height; NULL
  // for none. The engine must have been created with the branch's weights in
  // NM_ANIMA_CONTROL, or the call fails.
  const uint8_t *control_image_rgb;
  int control_width;
  int control_height;
  // What the branch adds is multiplied by this; 0 is off.
  float control_strength;
  // The share of the steps the branch runs for, from the first: 0.5 is the
  // first half. 0 is unset: every step.
  float control_end;
  // The share of the steps the inpaint mask holds for: at 0.8 the last fifth
  // is drawn without it, over the seam, and what it protected drifts a little.
  // 0 is unset: to the end.
  float mask_end;
  // --- ABI 114 ---
  // An engine created with NM_ANIMA_LLLITE (and without NM_ANIMA_CONTROL)
  // reads control_image_rgb as the picture of a body, shaded, on black, with
  // the strength and end above. The share of the steps it starts after:
  float control_start;
  // The second net of the same file reads the start image and its mask and
  // draws the hole to fit what is around it. 0 is off.
  float scene_strength;
  float scene_start;
  // 0 is unset: to the end.
  float scene_end;
} dit_gen_params;

// Called for sampling and for long auxiliary work so callers can still cancel
// while weights/VAE tiles are running. total_steps is the effective sampling
// step count during sampling, and 0 during auxiliary work. Returning false
// asks the engine to cancel the generation.
typedef bool (*dit_progress_cb)(int step, int total_steps, float step_seconds,
                                void *user_data);

// Per-step preview, RGB8, only when the engine was asked for previews.
typedef void (*dit_preview_cb)(int step, const uint8_t *rgb, int width,
                               int height, void *user_data);

typedef void (*dit_log_cb)(int level, const char *text, void *user_data);

// ABI 110: the generated soundtrack, float samples in [-1, 1], interleaved by
// channel, valid only during the call. Called once, before the frames, when the
// model made audio and dit_video_params.on_audio is set.
typedef void (*dit_audio_cb)(const float *samples, uint64_t sample_count,
                             int channels, int sample_rate, void *user_data);

// --- ABI 106: video ---
typedef struct {
  const char *prompt;
  const char *negative_prompt;
  int width;
  int height;
  // Frame count (Wan: 4n+1) and the playback rate the model was trained at.
  int frames;
  int fps;
  int steps;
  float cfg_scale;
  // 0 leaves the model default.
  float flow_shift;
  int64_t seed;
  const char *sample_method;
  // An explicit sigma schedule, sigma_count values ending in 0; NULL for the
  // scheduler's own. Its length sets the step count.
  const float *sigmas;
  int sigma_count;
  // Image to video: RGB8 start frame, start_width * start_height * 3 bytes,
  // NULL for text to video.
  const uint8_t *start_image_rgb;
  int start_width;
  int start_height;
  // Decoder tiling: temporal tiling plus stable-diffusion.cpp's
  // extra_tiling_args (e.g. "temporal_tile_frames=6,temporal_tile_overlap=2");
  // vae_tile_size > 0 also tiles spatially.
  bool temporal_tiling;
  const char *tiling_args;
  int vae_tile_size;
  float vae_tile_overlap;
  const char *const *lora_paths;
  const float *lora_multipliers;
  int lora_count;
  // --- ABI 107: Wan 2.2 Fun Control ---
  // Control video: control_count RGB8 frames of control_width x control_height,
  // back to back; NULL / 0 for none. The engine resizes them to width x height.
  const uint8_t *control_rgb;
  int control_count;
  int control_width;
  int control_height;
  // Reference picture (Fun Control's ref_conv): RGB8, NULL for none.
  const uint8_t *ref_image_rgb;
  int ref_width;
  int ref_height;
  // --- ABI 110 ---
  // Receives the soundtrack of a model that makes one (MiniMax-H3); NULL drops
  // it. Gets generate_video's user_data.
  dit_audio_cb on_audio;
  // --- ABI 113: MiniMax-H3, a clip that goes on where another one ended ---
  // A file this clip's last picture and sound latents (22 frames, or 5 when it
  // has no more) are left in for the next one; NULL for none. The clip is not
  // failed when it cannot be written: look whether the file is there.
  const char *keep_latents_path;
  // Such a file, of the same size and frame rate: this clip's first
  // continue_frames frames (5 or 22) are its last ones, picture and sound, held
  // through every step and decoded again with the rest. Not with a start image;
  // a reference picture may come along. NULL for none.
  const char *continue_latents_path;
  int continue_frames;
} dit_video_params;

// One decoded frame, RGB8, valid only during the call. Frames arrive in order
// after sampling and decode; returning false stops delivery and fails the
// generation.
typedef bool (*dit_frame_cb)(int index, int count, const uint8_t *rgb,
                             int width, int height, void *user_data);

// --- ABI 111 ---
// An ESRGAN-family upscaler the person imported (a .pth / .safetensors from CivitAI), through
// stable-diffusion.cpp's own upscaler. Needs no dit_ctx: the backend calls it from any process.
typedef struct {
  const char *model_path;
  // ggml device spec, e.g. "HTP0" or "CPU"; NULL = the engine's default.
  const char *backend;
  int n_threads;
  // Tile edge in pixels (0 = the engine's default); smaller tiles, less memory.
  int tile_size;
  // The picture, interleaved RGB8.
  const uint8_t *rgb;
  int width;
  int height;
} dit_upscale_params;

typedef struct {
  int abi_version;

  // Returns NULL on failure; the reason is available from last_error(NULL).
  dit_ctx *(*create)(const dit_ctx_params *params);
  void (*destroy)(dit_ctx *ctx);

  // Writes an interleaved RGB8/RGBA8 image into *out_pixels and its channel
  // count into *out_channels, owned by the engine until free_image(). Returns
  // false on failure or cancellation.
  bool (*generate)(dit_ctx *ctx, const dit_gen_params *params,
                   dit_progress_cb progress, dit_preview_cb preview,
                   void *user_data, uint8_t **out_pixels, int *out_width,
                   int *out_height, int *out_channels);
  void (*free_image)(uint8_t *pixels);

  // Last failure on this context, or the last create() failure when ctx is
  // NULL. Valid until the next call on the same context.
  const char *(*last_error)(const dit_ctx *ctx);

  void (*set_log_callback)(dit_log_cb cb, void *user_data);

  // Preview cadence: 0 disables previews entirely.
  void (*set_preview_interval)(dit_ctx *ctx, int interval);

  // --- ABI 106 ---
  // Text or image to video. Frames go to on_frame; previews (first frame of
  // the projected latent) to preview. Returns false on failure/cancellation.
  bool (*generate_video)(dit_ctx *ctx, const dit_video_params *params,
                         dit_progress_cb progress, dit_preview_cb preview,
                         dit_frame_cb on_frame, void *user_data);

  // --- ABI 111 ---
  // Upscales params->rgb by the model's own factor into *out_rgb (RGB8, owned by
  // the engine until free_image()). False on failure, the reason in last_error(NULL).
  bool (*upscale)(const dit_upscale_params *params, uint8_t **out_rgb,
                  int *out_width, int *out_height, int *out_factor);
} dit_engine_api;

// The engine's only exported symbol. Returns NULL when the engine cannot serve
// the requested ABI version.
const dit_engine_api *dit_engine_get_api(int requested_abi_version);

typedef const dit_engine_api *(*dit_engine_get_api_fn)(int);

// --- Optional, looked up by name; an engine before dit/300 has neither ---
// Ends the picture generate() is drawing after its last whole step (the first one at the earliest): the denoised prediction
// of that step is decoded and returned as the picture. From any thread. False when none is being drawn.
bool dit_engine_finish(void);
// The step the last generate() was ended after, 0 when it ran its whole schedule. Read after generate() returned.
int dit_engine_finished_at(void);

typedef bool (*dit_engine_finish_fn)(void);
typedef int (*dit_engine_finished_at_fn)(void);

// nightmare (dit/310): Kandinsky ImageSR 2.0, a picture made sharper at its own size or 2 or 4 times it. A symbol of its own, as
// the two above and for the same reason. size: sizeof(dit_restore_params) of the caller, so that fields can be added at the end.
typedef struct {
  uint32_t size;
  const char *model_path;
  const char *vae_path;
  int tiny_vae;          // vae_path is taef1, not FLUX.1's
  const uint8_t *rgb;
  int width;
  int height;
  int factor;            // 1, 2 or 4
  int creativity;        // 0 to 8, 4 is the model's own default
  int keep_colours;      // the picture's own colours are put back
  int n_threads;
  int enable_mmap;
  const char *backend;   // as in dit_engine_params
  const char *params_backend;
  // before each step (every tile is encoded, run and decoded), and once at the end; 0 stops the run
  int (*on_step)(int done, int total, void *user_data);
  void *user_data;
  float max_vram;        // GiB of the model on the accelerator at once; 0 all of it, below 0 what DIT_MAX_VRAM says
} dit_restore_params;

// 0 and *out_rgb (freed with free_image of the table), 1 failed (last_error(nullptr) says why), 2 stopped by on_step
int dit_engine_restore(const dit_restore_params *params, uint8_t **out_rgb, int *out_width, int *out_height);
typedef int (*dit_engine_restore_fn)(const dit_restore_params *, uint8_t **, int *, int *);

#ifdef __cplusplus
}
#endif

#endif  // DITENGINE_H
