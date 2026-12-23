#include "clawd_core.hpp"

#include <zlib.h>

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

namespace clawd {
namespace {

struct Rect {
    int x = 0;
    int y = 0;
    int w = 0;
    int h = 0;
};

bool is_exact_grid(const Frame& fr, int block) {
    for (int by = 0; by < fr.height; by += block) {
        for (int bx = 0; bx < fr.width; bx += block) {
            const uint32_t ref = fr.argb[static_cast<size_t>(by) * fr.width + bx];
            for (int dy = 0; dy < block; ++dy) {
                const size_t row = static_cast<size_t>(by + dy) * fr.width + bx;
                for (int dx = 0; dx < block; ++dx) {
                    if (fr.argb[row + static_cast<size_t>(dx)] != ref) return false;
                }
            }
        }
    }
    return true;
}

int detect_grid_divisor(const Frame& fr) {
    for (int g : {12, 8, 4, 2}) {
        if (fr.width % g == 0 && fr.height % g == 0 && is_exact_grid(fr, g)) {
            return g;
        }
    }
    return 1;
}

std::vector<Frame> subsample(std::span<const Frame> frames, int stride) {
    if (stride <= 1 || frames.size() <= 2) {
        return std::vector<Frame>(frames.begin(), frames.end());
    }
    std::vector<Frame> out;
    for (size_t i = 0; i < frames.size(); i += static_cast<size_t>(stride)) {
        int combined = 0;
        const size_t end = std::min(frames.size(), i + static_cast<size_t>(stride));
        for (size_t j = i; j < end; ++j) combined += frames[j].duration_ms;
        Frame f = frames[i];
        f.duration_ms = combined;
        out.push_back(std::move(f));
    }
    return out;
}

std::vector<uint32_t> downsample_nearest(const Frame& fr, int gw, int gh) {
    std::vector<uint32_t> out(static_cast<size_t>(gw) * static_cast<size_t>(gh));
    for (int y = 0; y < gh; ++y) {
        const int sy = (y * fr.height) / gh;
        const size_t src = static_cast<size_t>(sy) * fr.width;
        const size_t dst = static_cast<size_t>(y) * gw;
        for (int x = 0; x < gw; ++x) {
            const int sx = (x * fr.width) / gw;
            out[dst + static_cast<size_t>(x)] = fr.argb[src + static_cast<size_t>(sx)];
        }
    }
    return out;
}

// 2D greedy rectangle merging grouped by ARGB color
std::unordered_map<uint32_t, std::vector<Rect>> merge_rects(
    const std::vector<uint32_t>& px, int w, int h) {
    std::vector<uint8_t> visited(static_cast<size_t>(w) * static_cast<size_t>(h), 0);
    std::unordered_map<uint32_t, std::vector<Rect>> by_color;

    for (int y = 0; y < h; ++y) {
        const size_t row = static_cast<size_t>(y) * w;
        for (int x = 0; x < w; ++x) {
            const size_t idx = row + static_cast<size_t>(x);
            if (visited[idx]) continue;
            const uint32_t color = px[idx];
            if ((color >> 24) == 0) continue;

            int rw = 1;
            while (x + rw < w && !visited[row + x + rw] && px[row + x + rw] == color) {
                ++rw;
            }
            int rh = 1;
            while (y + rh < h) {
                const size_t nr = static_cast<size_t>(y + rh) * w;
                bool ok = true;
                for (int dx = 0; dx < rw; ++dx) {
                    const size_t ni = nr + x + dx;
                    if (visited[ni] || px[ni] != color) {
                        ok = false;
                        break;
                    }
                }
                if (!ok) break;
                ++rh;
            }

            for (int dy = 0; dy < rh; ++dy) {
                const size_t rr = static_cast<size_t>(y + dy) * w;
                for (int dx = 0; dx < rw; ++dx) {
                    visited[rr + x + dx] = 1;
                }
            }
            by_color[color].push_back(Rect{x, y, rw, rh});
        }
    }
    return by_color;
}

void append_num(std::string& s, double v, int decimals) {
    char buf[32];
    if (decimals == 1) {
        double r = std::round(v * 10.0) / 10.0;
        if (r == std::trunc(r)) {
            std::snprintf(buf, sizeof(buf), "%.0f", r);
        } else {
            std::snprintf(buf, sizeof(buf), "%.1f", r);
        }
    } else {
        double r = std::round(v * 100.0) / 100.0;
        if (r == 0.0 || r == 1.0) {
            std::snprintf(buf, sizeof(buf), "%.0f", r);
        } else {
            std::snprintf(buf, sizeof(buf), "%.2f", r);
        }
    }
    s.append(buf);
}

std::string build_lottie_json(
    const std::vector<Frame>& frames,
    int gw,
    int gh,
    const TgsOptions& opts) {
    const bool is480 = (frames[0].width == 480 && frames[0].height == 480);
    const double usable = is480 ? 480.0 : static_cast<double>(opts.canvas_size);
    const double scale = std::min(usable / gw, usable / gh);
    const double ox = (opts.canvas_size - gw * scale) * 0.5;
    const double oy = (opts.canvas_size - gh * scale) * 0.5;

    int total_ms = 0;
    for (const auto& f : frames) total_ms += std::max(16, f.duration_ms);
    const double time_scale = std::min(1.0, 2950.0 / static_cast<double>(total_ms));

    std::vector<int> spans(frames.size(), 1);
    int sum_spans = 0;
    for (size_t i = 0; i < frames.size(); ++i) {
        spans[i] = std::max(1, static_cast<int>(std::lround(frames[i].duration_ms * time_scale * opts.fps / 1000.0)));
        sum_spans += spans[i];
    }
    if (sum_spans > opts.max_frames_op) {
        const double shrink = static_cast<double>(opts.max_frames_op) / sum_spans;
        sum_spans = 0;
        for (int& sp : spans) {
            sp = std::max(1, static_cast<int>(sp * shrink));
            sum_spans += sp;
        }
    }

    std::string out;
    out.reserve(65536);
    out += "{\"tgs\":1,\"v\":\"5.5.2\",\"fr\":";
    out += std::to_string(opts.fps);
    out += ",\"ip\":0,\"op\":";
    out += std::to_string(std::max(2, std::min(sum_spans, opts.max_frames_op)));
    out += ",\"w\":";
    out += std::to_string(opts.canvas_size);
    out += ",\"h\":";
    out += std::to_string(opts.canvas_size);
    out += ",\"nm\":\"s\",\"ddd\":0,\"assets\":[],\"layers\":[";

    int cur_frame = 0;
    int layer_idx = 0;
    for (size_t fi = 0; fi < frames.size(); ++fi) {
        if (cur_frame >= opts.max_frames_op) break;
        const int span = std::min(spans[fi], opts.max_frames_op - cur_frame);
        if (span <= 0) continue;

        const auto small = downsample_nearest(frames[fi], gw, gh);
        const auto by_color = merge_rects(small, gw, gh);

        if (layer_idx > 0) out.push_back(',');
        ++layer_idx;

        out += "{\"ddd\":0,\"ind\":";
        out += std::to_string(layer_idx);
        out += ",\"ty\":4,\"nm\":\"f";
        out += std::to_string(fi);
        out += "\",\"sr\":1,\"ks\":{\"o\":{\"a\":0,\"k\":100},\"r\":{\"a\":0,\"k\":0},"
               "\"p\":{\"a\":0,\"k\":[0,0,0]},\"a\":{\"a\":0,\"k\":[0,0,0]},"
               "\"s\":{\"a\":0,\"k\":[100,100,100]}},\"ao\":0,\"shapes\":[";

        bool first_group = true;
        for (const auto& [argb, rects] : by_color) {
            if (!first_group) out.push_back(',');
            first_group = false;

            const double a = static_cast<double>((argb >> 24) & 0xFFu);
            const double r = static_cast<double>((argb >> 16) & 0xFFu);
            const double g = static_cast<double>((argb >> 8) & 0xFFu);
            const double b = static_cast<double>(argb & 0xFFu);

            out += "{\"ty\":\"gr\",\"it\":[";
            for (const auto& rc : rects) {
                out += "{\"ty\":\"rc\",\"d\":1,\"s\":{\"a\":0,\"k\":[";
                append_num(out, rc.w * scale, 1);
                out.push_back(',');
                append_num(out, rc.h * scale, 1);
                out += "]},\"p\":{\"a\":0,\"k\":[";
                append_num(out, ox + (rc.x + rc.w * 0.5) * scale, 1);
                out.push_back(',');
                append_num(out, oy + (rc.y + rc.h * 0.5) * scale, 1);
                out += "]},\"r\":{\"a\":0,\"k\":0}},";
            }
            out += "{\"ty\":\"fl\",\"c\":{\"a\":0,\"k\":[";
            append_num(out, r / 255.0, 2);
            out.push_back(',');
            append_num(out, g / 255.0, 2);
            out.push_back(',');
            append_num(out, b / 255.0, 2);
            out += ",1]},\"o\":{\"a\":0,\"k\":";
            append_num(out, a * 100.0 / 255.0, 1);
            out += "},\"r\":1},{\"ty\":\"tr\",\"p\":{\"a\":0,\"k\":[0,0]},\"a\":{\"a\":0,\"k\":[0,0]},"
                   "\"s\":{\"a\":0,\"k\":[100,100]},\"r\":{\"a\":0,\"k\":0},\"o\":{\"a\":0,\"k\":100}}]}";
        }

        out += "],\"ip\":";
        out += std::to_string(cur_frame);
        out += ",\"op\":";
        out += std::to_string(cur_frame + span);
        out += ",\"st\":0}";
        cur_frame += span;
    }

    out += "]}";
    return out;
}

std::vector<uint8_t> gzip_best(const std::string& input) {
    z_stream zs{};
    // 15 + 16 enables gzip header/trailer
    if (deflateInit2(&zs, Z_BEST_COMPRESSION, Z_DEFLATED, 15 + 16, 9, Z_DEFAULT_STRATEGY) != Z_OK) {
        throw std::runtime_error("zlib deflateInit2 failed");
    }
    struct ZGuard {
        z_stream* s;
        ~ZGuard() { deflateEnd(s); }
    } guard{&zs};

    zs.next_in = reinterpret_cast<Bytef*>(const_cast<char*>(input.data()));
    zs.avail_in = static_cast<uInt>(input.size());

    std::vector<uint8_t> out;
    out.resize(deflateBound(&zs, static_cast<uLong>(input.size())));
    zs.next_out = out.data();
    zs.avail_out = static_cast<uInt>(out.size());

    const int ret = deflate(&zs, Z_FINISH);
    if (ret != Z_STREAM_END) {
        throw std::runtime_error("zlib deflate failed");
    }
    out.resize(zs.total_out);
    return out;
}

} // namespace

std::vector<uint8_t> encode_tgs(
    std::span<const Frame> raw_frames,
    const TgsOptions& opts) {
    if (raw_frames.empty()) {
        throw std::runtime_error("Cannot encode empty frame list to TGS");
    }

    const int grid = detect_grid_divisor(raw_frames[0]);
    const int native_w = raw_frames[0].width / grid;
    const int native_h = raw_frames[0].height / grid;
    const int max_native = std::max(native_w, native_h);

    std::vector<int> candidates;
    for (int d : {max_native, 48, 40, 32, 24, 16}) {
        if (d > 0 && d <= max_native &&
            std::find(candidates.begin(), candidates.end(), d) == candidates.end()) {
            candidates.push_back(d);
        }
    }

    std::vector<uint8_t> last;
    for (int stride : {1, 2, 3}) {
        const auto sampled = subsample(raw_frames, stride);
        for (int max_dim : candidates) {
            int tw = 1, th = 1;
            if (native_w >= native_h) {
                tw = max_dim;
                th = std::max(1, static_cast<int>(std::lround(native_h * static_cast<double>(max_dim) / native_w)));
            } else {
                th = max_dim;
                tw = std::max(1, static_cast<int>(std::lround(native_w * static_cast<double>(max_dim) / native_h)));
            }
            const auto json = build_lottie_json(sampled, tw, th, opts);
            last = gzip_best(json);
            if (static_cast<int>(last.size()) < opts.max_bytes) {
                return last;
            }
        }
    }
    return last;
}

} // namespace clawd
