#include "clawd_core.h"
#include "clawd_core.hpp"

#include <cstdlib>
#include <cstring>
#include <span>
#include <vector>

namespace {

int fill_buffer(const std::vector<uint8_t>& src, ClawdBuffer* out) {
    if (!out) return -1;
    out->data = nullptr;
    out->size = 0;
    if (src.empty()) return -2;
    auto* mem = static_cast<uint8_t*>(std::malloc(src.size()));
    if (!mem) return -3;
    std::memcpy(mem, src.data(), src.size());
    out->data = mem;
    out->size = src.size();
    return 0;
}

clawd::Frame frame_from_rgba(const uint8_t* rgba, int w, int h, int duration_ms = 500) {
    clawd::Frame f;
    f.width = w;
    f.height = h;
    f.duration_ms = duration_ms;
    const size_t n = static_cast<size_t>(w) * static_cast<size_t>(h);
    f.argb.resize(n);
    for (size_t i = 0; i < n; ++i) {
        const uint32_t r = rgba[i * 4 + 0];
        const uint32_t g = rgba[i * 4 + 1];
        const uint32_t b = rgba[i * 4 + 2];
        const uint32_t a = rgba[i * 4 + 3];
        f.argb[i] = (a << 24) | (r << 16) | (g << 8) | b;
    }
    return f;
}

} // namespace

namespace clawd {
const char* core_version() noexcept {
    return "clawd-core 1.0.0 (C++20 / libwebp 1.5.0 / zlib)";
}
} // namespace clawd

extern "C" {

const char* clawd_version(void) {
    return clawd::core_version();
}

void clawd_free(ClawdBuffer* buf) {
    if (!buf) return;
    std::free(buf->data);
    buf->data = nullptr;
    buf->size = 0;
}

int clawd_gif_to_webp(const uint8_t* gif_data, size_t gif_size, ClawdBuffer* out_webp) {
    if (!gif_data || gif_size == 0 || !out_webp) return -1;
    try {
        auto frames = clawd::decode_gif(std::span<const uint8_t>(gif_data, gif_size));
        auto webp = clawd::encode_animated_webp(frames);
        return fill_buffer(webp, out_webp);
    } catch (...) {
        return -10;
    }
}

int clawd_rgba_to_webp(const uint8_t* rgba_data, int width, int height, ClawdBuffer* out_webp) {
    if (!rgba_data || width <= 0 || height <= 0 || !out_webp) return -1;
    try {
        auto f = frame_from_rgba(rgba_data, width, height);
        auto webp = clawd::encode_animated_webp(std::span<const clawd::Frame>(&f, 1));
        return fill_buffer(webp, out_webp);
    } catch (...) {
        return -10;
    }
}

int clawd_gif_to_tgs(const uint8_t* gif_data, size_t gif_size, ClawdBuffer* out_tgs) {
    if (!gif_data || gif_size == 0 || !out_tgs) return -1;
    try {
        auto frames = clawd::decode_gif(std::span<const uint8_t>(gif_data, gif_size));
        auto tgs = clawd::encode_tgs(frames);
        return fill_buffer(tgs, out_tgs);
    } catch (...) {
        return -10;
    }
}

int clawd_rgba_to_tgs(const uint8_t* rgba_data, int width, int height, ClawdBuffer* out_tgs) {
    if (!rgba_data || width <= 0 || height <= 0 || !out_tgs) return -1;
    try {
        auto f = frame_from_rgba(rgba_data, width, height);
        auto tgs = clawd::encode_tgs(std::span<const clawd::Frame>(&f, 1));
        return fill_buffer(tgs, out_tgs);
    } catch (...) {
        return -10;
    }
}

int clawd_gif_best_frame_rgba(
    const uint8_t* gif_data,
    size_t gif_size,
    int* out_width,
    int* out_height,
    ClawdBuffer* out_rgba) {
    if (!gif_data || gif_size == 0 || !out_width || !out_height || !out_rgba) return -1;
    try {
        auto frames = clawd::decode_gif(std::span<const uint8_t>(gif_data, gif_size));
        auto rgba = clawd::extract_best_frame_rgba(frames, *out_width, *out_height);
        return fill_buffer(rgba, out_rgba);
    } catch (...) {
        return -10;
    }
}

} // extern "C"
