#ifndef CLAWD_CORE_H
#define CLAWD_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct ClawdBuffer {
    uint8_t* data;
    size_t size;
} ClawdBuffer;

/* Returns static version string, e.g. "clawd-core 1.0.0 (C++20 / libwebp 1.5.0 / zlib)" */
const char* clawd_version(void);

/* Frees a buffer returned by any clawd_* encoding function */
void clawd_free(ClawdBuffer* buf);

/* Converts an animated GIF buffer to a 512x512 WhatsApp animated WebP (<500 KB). Returns 0 on success. */
int clawd_gif_to_webp(const uint8_t* gif_data, size_t gif_size, ClawdBuffer* out_webp);

/* Converts a single RGBA8888 image (e.g. PNG decoded on platform) to a 512x512 animated WebP. Returns 0 on success. */
int clawd_rgba_to_webp(const uint8_t* rgba_data, int width, int height, ClawdBuffer* out_webp);

/* Converts an animated GIF buffer to a Telegram vector Lottie .tgs (<64 KB). Returns 0 on success. */
int clawd_gif_to_tgs(const uint8_t* gif_data, size_t gif_size, ClawdBuffer* out_tgs);

/* Converts a single RGBA8888 image to a Telegram vector Lottie .tgs (<64 KB). Returns 0 on success. */
int clawd_rgba_to_tgs(const uint8_t* rgba_data, int width, int height, ClawdBuffer* out_tgs);

/* Decodes a GIF and returns the frame with the most opaque pixels as RGBA8888 bytes. Returns 0 on success. */
int clawd_gif_best_frame_rgba(
    const uint8_t* gif_data,
    size_t gif_size,
    int* out_width,
    int* out_height,
    ClawdBuffer* out_rgba);

#ifdef __cplusplus
}
#endif

#endif /* CLAWD_CORE_H */
