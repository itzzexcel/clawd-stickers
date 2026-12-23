#include "clawd_core.hpp"

#include <webp/encode.h>
#include <webp/mux.h>

#include <algorithm>
#include <cmath>
#include <cstring>
#include <stdexcept>

namespace clawd {
namespace {

std::vector<Frame> normalize_frames(std::span<const Frame> raw_frames, const WebpOptions& opts) {
    const int size = opts.canvas_size;
    std::vector<Frame> out;
    out.reserve(raw_frames.size());

    for (const auto& fr : raw_frames) {
        Frame dst;
        dst.width = size;
        dst.height = size;
        dst.duration_ms = std::max(opts.min_frame_duration_ms, fr.duration_ms);
        dst.argb.assign(static_cast<size_t>(size) * static_cast<size_t>(size), 0);

        if (fr.width == 480 && fr.height == 480 && size == 512) {
            constexpr int ox = 16;
            constexpr int oy = 16;
            for (int y = 0; y < 480; ++y) {
                std::memcpy(
                    dst.argb.data() + static_cast<size_t>(y + oy) * size + ox,
                    fr.argb.data() + static_cast<size_t>(y) * 480,
                    480 * sizeof(uint32_t));
            }
        } else {
            const int target = (fr.width == fr.height && fr.width <= 256) ? size : (size - 32);
            const double scale = std::min(
                static_cast<double>(target) / fr.width,
                static_cast<double>(target) / fr.height);
            const int nw = std::max(1, static_cast<int>(std::lround(fr.width * scale)));
            const int nh = std::max(1, static_cast<int>(std::lround(fr.height * scale)));
            const int ox = (size - nw) / 2;
            const int oy = (size - nh) / 2;

            for (int dy = 0; dy < nh; ++dy) {
                const int sy = (dy * fr.height) / nh;
                const size_t dst_row = static_cast<size_t>(dy + oy) * size + static_cast<size_t>(ox);
                const size_t src_row = static_cast<size_t>(sy) * static_cast<size_t>(fr.width);
                for (int dx = 0; dx < nw; ++dx) {
                    const int sx = (dx * fr.width) / nw;
                    dst.argb[dst_row + static_cast<size_t>(dx)] = fr.argb[src_row + static_cast<size_t>(sx)];
                }
            }
        }
        out.push_back(std::move(dst));
    }

    // WhatsApp requires animated packs to have >= 2 frames per sticker
    if (out.size() == 1) {
        out[0].duration_ms = 500;
        Frame dup = out[0];
        const uint32_t px = dup.argb[0];
        const uint32_t alpha = (px >> 24) & 0xFFu;
        dup.argb[0] = (alpha == 0)
            ? 0x01000000u
            : (((alpha - 1) << 24) | (px & 0x00FFFFFFu));
        out.push_back(std::move(dup));
    }

    // Cap total animation duration <= max_duration_ms
    int total_ms = 0;
    for (const auto& f : out) total_ms += f.duration_ms;
    if (total_ms > opts.max_duration_ms) {
        const double factor = static_cast<double>(opts.max_duration_ms) / total_ms;
        for (auto& f : out) {
            f.duration_ms = std::max(
                opts.min_frame_duration_ms,
                static_cast<int>(std::lround(f.duration_ms * factor)));
        }
    }

    return out;
}

std::vector<uint8_t> argb_to_rgba(const std::vector<uint32_t>& argb) {
    std::vector<uint8_t> rgba(argb.size() * 4);
    for (size_t i = 0; i < argb.size(); ++i) {
        const uint32_t c = argb[i];
        rgba[i * 4 + 0] = static_cast<uint8_t>((c >> 16) & 0xFFu);
        rgba[i * 4 + 1] = static_cast<uint8_t>((c >> 8) & 0xFFu);
        rgba[i * 4 + 2] = static_cast<uint8_t>(c & 0xFFu);
        rgba[i * 4 + 3] = static_cast<uint8_t>((c >> 24) & 0xFFu);
    }
    return rgba;
}

std::vector<uint8_t> encode_with_libwebp(
    const std::vector<Frame>& frames,
    int canvas_size,
    bool lossless,
    float quality,
    int method) {

    WebPAnimEncoderOptions enc_opts;
    if (!WebPAnimEncoderOptionsInit(&enc_opts)) {
        throw std::runtime_error("WebPAnimEncoderOptionsInit failed");
    }
    enc_opts.anim_params.bgcolor = 0;
    enc_opts.anim_params.loop_count = 0;
    enc_opts.minimize_size = 1;
    enc_opts.allow_mixed = 0;

    WebPAnimEncoder* enc = WebPAnimEncoderNew(canvas_size, canvas_size, &enc_opts);
    if (!enc) {
        throw std::runtime_error("WebPAnimEncoderNew failed");
    }

    struct EncGuard {
        WebPAnimEncoder* p;
        ~EncGuard() { WebPAnimEncoderDelete(p); }
    } guard{enc};

    WebPConfig config;
    if (!WebPConfigInit(&config)) {
        throw std::runtime_error("WebPConfigInit failed");
    }
    config.lossless = lossless ? 1 : 0;
    config.quality = quality;
    config.method = method;
    config.exact = 0;
    if (!WebPValidateConfig(&config)) {
        throw std::runtime_error("Invalid WebPConfig");
    }

    int timestamp_ms = 0;
    for (const auto& fr : frames) {
        WebPPicture pic;
        if (!WebPPictureInit(&pic)) {
            throw std::runtime_error("WebPPictureInit failed");
        }
        pic.use_argb = 1;
        pic.width = canvas_size;
        pic.height = canvas_size;

        auto rgba = argb_to_rgba(fr.argb);
        if (!WebPPictureImportRGBA(&pic, rgba.data(), canvas_size * 4)) {
            WebPPictureFree(&pic);
            throw std::runtime_error("WebPPictureImportRGBA failed");
        }
        const int ok = WebPAnimEncoderAdd(enc, &pic, timestamp_ms, &config);
        WebPPictureFree(&pic);
        if (!ok) {
            throw std::runtime_error(
                std::string("WebPAnimEncoderAdd failed: ") + WebPAnimEncoderGetError(enc));
        }
        timestamp_ms += fr.duration_ms;
    }

    if (!WebPAnimEncoderAdd(enc, nullptr, timestamp_ms, nullptr)) {
        throw std::runtime_error(
            std::string("WebPAnimEncoderAdd flush failed: ") + WebPAnimEncoderGetError(enc));
    }

    WebPData webp_data;
    WebPDataInit(&webp_data);
    if (!WebPAnimEncoderAssemble(enc, &webp_data)) {
        WebPDataClear(&webp_data);
        throw std::runtime_error(
            std::string("WebPAnimEncoderAssemble failed: ") + WebPAnimEncoderGetError(enc));
    }

    std::vector<uint8_t> result(webp_data.bytes, webp_data.bytes + webp_data.size);
    WebPDataClear(&webp_data);
    return result;
}

} // namespace

std::vector<uint8_t> encode_animated_webp(
    std::span<const Frame> raw_frames,
    const WebpOptions& opts) {
    if (raw_frames.empty()) {
        throw std::runtime_error("Cannot encode empty frame list to WebP");
    }

    const auto frames = normalize_frames(raw_frames, opts);

    // Try lossless first (exact pixel art, tiny output via libwebp WebPAnimEncoder)
    auto bytes = encode_with_libwebp(frames, opts.canvas_size, true, 80.0f, 4);
    if (static_cast<int>(bytes.size()) < opts.max_bytes) return bytes;

    bytes = encode_with_libwebp(frames, opts.canvas_size, true, 80.0f, 6);
    if (static_cast<int>(bytes.size()) < opts.max_bytes) return bytes;

    // Fallback to lossy qualities if still >= max_bytes
    for (float q : {85.0f, 70.0f, 55.0f, 40.0f}) {
        bytes = encode_with_libwebp(frames, opts.canvas_size, false, q, 4);
        if (static_cast<int>(bytes.size()) < opts.max_bytes) return bytes;
    }

    throw std::runtime_error("Animated WebP exceeded max byte limit");
}

} // namespace clawd
