#pragma once

#include <cstdint>
#include <span>
#include <string>
#include <vector>

namespace clawd {

struct Frame {
    int width = 0;
    int height = 0;
    int duration_ms = 100;
    std::vector<uint32_t> argb; // 0xAARRGGBB
};

struct WebpOptions {
    int canvas_size = 512;
    int max_bytes = 500000;
    int max_duration_ms = 10000;
    int min_frame_duration_ms = 8;
};

struct TgsOptions {
    int canvas_size = 512;
    int fps = 60;
    int max_frames_op = 180; // 3.0s @ 60fps
    int max_bytes = 64000;
};

// GIF87a / GIF89a decoder (LZW, interlacing, transparency, disposal 0..3)
std::vector<Frame> decode_gif(std::span<const uint8_t> data);

// Animated WebP encoder powered by official Google libwebp (WebPAnimEncoder)
std::vector<uint8_t> encode_animated_webp(
    std::span<const Frame> raw_frames,
    const WebpOptions& opts = {});

// Telegram vector Lottie .tgs encoder (2D greedy rect merge + zlib gzip)
std::vector<uint8_t> encode_tgs(
    std::span<const Frame> raw_frames,
    const TgsOptions& opts = {});

// Select frame with the most non-transparent pixels and return packed RGBA bytes
std::vector<uint8_t> extract_best_frame_rgba(
    std::span<const Frame> frames,
    int& out_width,
    int& out_height);

// Human-readable engine version string
const char* core_version() noexcept;

} // namespace clawd
