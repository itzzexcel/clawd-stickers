#include "clawd_core.hpp"

#include <algorithm>
#include <array>
#include <cstring>
#include <stdexcept>

namespace clawd {
namespace {

constexpr int kMaxStack = 4096;
constexpr int kDefaultDelayMs = 100;

class ByteReader {
public:
    explicit ByteReader(std::span<const uint8_t> data) : data_(data) {}

    bool eof() const noexcept { return pos_ >= data_.size(); }

    uint8_t read_u8() noexcept {
        if (pos_ >= data_.size()) return 0;
        return data_[pos_++];
    }

    uint16_t read_u16le() noexcept {
        uint16_t lo = read_u8();
        uint16_t hi = read_u8();
        return static_cast<uint16_t>(lo | (hi << 8));
    }

    void skip(size_t count) noexcept {
        pos_ = std::min(data_.size(), pos_ + count);
    }

    std::vector<uint8_t> read_bytes(size_t count) {
        size_t actual = std::min(count, data_.size() - pos_);
        std::vector<uint8_t> out(data_.begin() + static_cast<ptrdiff_t>(pos_),
                                 data_.begin() + static_cast<ptrdiff_t>(pos_ + actual));
        pos_ += actual;
        return out;
    }

private:
    std::span<const uint8_t> data_;
    size_t pos_ = 0;
};

std::vector<uint32_t> read_color_table(ByteReader& r, int count) {
    std::vector<uint32_t> table(static_cast<size_t>(count));
    for (int i = 0; i < count; ++i) {
        uint32_t red = r.read_u8();
        uint32_t green = r.read_u8();
        uint32_t blue = r.read_u8();
        table[static_cast<size_t>(i)] = 0xFF000000u | (red << 16) | (green << 8) | blue;
    }
    return table;
}

void skip_sub_blocks(ByteReader& r) {
    while (!r.eof()) {
        uint8_t len = r.read_u8();
        if (len == 0) return;
        r.skip(len);
    }
}

std::vector<uint8_t> read_sub_blocks(ByteReader& r) {
    std::vector<uint8_t> out;
    while (!r.eof()) {
        uint8_t len = r.read_u8();
        if (len == 0) break;
        auto chunk = r.read_bytes(len);
        out.insert(out.end(), chunk.begin(), chunk.end());
    }
    return out;
}

std::vector<uint8_t> decode_lzw(std::span<const uint8_t> data, int min_code_size, size_t pixel_count) {
    std::vector<uint8_t> out(pixel_count, 0);
    if (pixel_count == 0 || min_code_size < 2 || min_code_size > 11) {
        return out;
    }

    const int clear_code = 1 << min_code_size;
    const int eoi_code = clear_code + 1;
    int available = eoi_code + 1;
    int code_size = min_code_size + 1;
    int code_mask = (1 << code_size) - 1;

    std::array<int, kMaxStack> prefix{};
    std::array<int, kMaxStack> suffix{};
    std::array<int, kMaxStack + 1> stack{};

    for (int c = 0; c < clear_code; ++c) {
        prefix[static_cast<size_t>(c)] = 0;
        suffix[static_cast<size_t>(c)] = c;
    }

    size_t bit_pos = 0;
    const size_t total_bits = data.size() * 8;

    auto read_code = [&]() -> int {
        if (bit_pos + static_cast<size_t>(code_size) > total_bits) return eoi_code;
        int val = 0;
        for (int b = 0; b < code_size; ++b) {
            size_t bi = (bit_pos + static_cast<size_t>(b)) >> 3;
            int shift = static_cast<int>((bit_pos + static_cast<size_t>(b)) & 7u);
            int bit = (data[bi] >> shift) & 1;
            val |= (bit << b);
        }
        bit_pos += static_cast<size_t>(code_size);
        return val;
    };

    int old_code = -1;
    int first = 0;
    int top = 0;
    size_t out_pos = 0;

    while (out_pos < pixel_count) {
        if (top == 0) {
            int code = read_code();
            if (code == eoi_code) break;
            if (code == clear_code) {
                code_size = min_code_size + 1;
                code_mask = (1 << code_size) - 1;
                available = eoi_code + 1;
                old_code = -1;
                continue;
            }
            if (old_code == -1) {
                if (code >= available) break;
                stack[static_cast<size_t>(top++)] = suffix[static_cast<size_t>(code)];
                old_code = code;
                first = code;
            } else {
                const int in_code = code;
                if (code == available) {
                    stack[static_cast<size_t>(top++)] = first;
                    code = old_code;
                } else if (code > available) {
                    break;
                }
                while (code >= clear_code) {
                    if (top >= static_cast<int>(stack.size())) break;
                    stack[static_cast<size_t>(top++)] = suffix[static_cast<size_t>(code)];
                    code = prefix[static_cast<size_t>(code)];
                }
                first = suffix[static_cast<size_t>(code)] & 0xFF;
                if (top < static_cast<int>(stack.size())) {
                    stack[static_cast<size_t>(top++)] = first;
                }
                if (available < kMaxStack) {
                    prefix[static_cast<size_t>(available)] = old_code;
                    suffix[static_cast<size_t>(available)] = first;
                    ++available;
                    if (available > code_mask && code_size < 12) {
                        ++code_size;
                        code_mask = (1 << code_size) - 1;
                    }
                }
                old_code = in_code;
            }
        }
        --top;
        out[out_pos++] = static_cast<uint8_t>(stack[static_cast<size_t>(top)]);
    }

    return out;
}

void paint_frame(
    std::vector<uint32_t>& canvas,
    int canvas_w,
    int canvas_h,
    int ix,
    int iy,
    int iw,
    int ih,
    std::span<const uint8_t> indices,
    std::span<const uint32_t> color_table,
    bool interlaced,
    bool has_transparency,
    int transparent_index) {

    int pass = 1;
    int inc = 8;
    int iline = 0;

    for (int row = 0; row < ih; ++row) {
        int line = row;
        if (interlaced) {
            if (iline >= ih) {
                ++pass;
                if (pass == 2) {
                    iline = 4;
                } else if (pass == 3) {
                    iline = 2;
                    inc = 4;
                } else if (pass == 4) {
                    iline = 1;
                    inc = 2;
                }
            }
            line = iline;
            iline += inc;
        }

        const int dy = iy + line;
        if (dy < 0 || dy >= canvas_h) continue;
        const size_t dst_row = static_cast<size_t>(dy) * static_cast<size_t>(canvas_w);
        const size_t src_row = static_cast<size_t>(row) * static_cast<size_t>(iw);

        for (int col = 0; col < iw; ++col) {
            const int dx = ix + col;
            if (dx < 0 || dx >= canvas_w) continue;
            const int color_idx = indices[src_row + static_cast<size_t>(col)];
            if (has_transparency && color_idx == transparent_index) continue;
            if (color_idx < static_cast<int>(color_table.size())) {
                canvas[dst_row + static_cast<size_t>(dx)] = color_table[static_cast<size_t>(color_idx)];
            }
        }
    }
}

} // namespace

std::vector<Frame> decode_gif(std::span<const uint8_t> data) {
    if (data.size() < 13) {
        throw std::runtime_error("GIF data too short");
    }
    ByteReader r(data);
    char header[7]{};
    for (int i = 0; i < 6; ++i) {
        header[i] = static_cast<char>(r.read_u8());
    }
    if (std::strcmp(header, "GIF87a") != 0 && std::strcmp(header, "GIF89a") != 0) {
        throw std::runtime_error(std::string("Unsupported GIF header: ") + header);
    }

    const int screen_w = r.read_u16le();
    const int screen_h = r.read_u16le();
    const uint8_t packed = r.read_u8();
    r.read_u8(); // background color index
    r.read_u8(); // pixel aspect ratio

    const bool has_gct = (packed & 0x80u) != 0;
    const int gct_size = has_gct ? (1 << ((packed & 0x07u) + 1)) : 0;
    const auto gct = has_gct ? read_color_table(r, gct_size) : std::vector<uint32_t>{};

    if (screen_w <= 0 || screen_h <= 0) {
        throw std::runtime_error("Invalid GIF dimensions");
    }

    std::vector<uint32_t> canvas(static_cast<size_t>(screen_w) * static_cast<size_t>(screen_h), 0);
    std::vector<uint32_t> prev_canvas;

    int disposal = 0;
    bool has_transparency = false;
    int transparent_index = 0;
    int delay_cs = 0;

    std::vector<Frame> frames;

    while (!r.eof()) {
        const uint8_t block = r.read_u8();
        if (block == 0x21) { // Extension
            const uint8_t label = r.read_u8();
            if (label == 0xF9) { // Graphic Control Extension
                const uint8_t size = r.read_u8();
                if (size == 4) {
                    const uint8_t gce_packed = r.read_u8();
                    disposal = (gce_packed >> 2) & 0x07;
                    has_transparency = (gce_packed & 0x01) != 0;
                    delay_cs = r.read_u16le();
                    transparent_index = r.read_u8();
                    r.read_u8(); // terminator
                } else {
                    r.skip(size);
                    skip_sub_blocks(r);
                }
            } else {
                skip_sub_blocks(r);
            }
        } else if (block == 0x2C) { // Image descriptor
            const int ix = r.read_u16le();
            const int iy = r.read_u16le();
            const int iw = r.read_u16le();
            const int ih = r.read_u16le();
            const uint8_t img_packed = r.read_u8();
            const bool has_lct = (img_packed & 0x80u) != 0;
            const bool interlaced = (img_packed & 0x40u) != 0;
            const auto lct = has_lct
                ? read_color_table(r, 1 << ((img_packed & 0x07u) + 1))
                : std::vector<uint32_t>{};
            const auto& table = has_lct ? lct : gct;

            const int min_code_size = r.read_u8();
            const auto compressed = read_sub_blocks(r);
            const auto indices = decode_lzw(
                compressed,
                min_code_size,
                static_cast<size_t>(iw) * static_cast<size_t>(ih));

            if (disposal == 3) {
                prev_canvas = canvas;
            }

            paint_frame(canvas, screen_w, screen_h, ix, iy, iw, ih,
                        indices, table, interlaced, has_transparency, transparent_index);

            Frame f;
            f.width = screen_w;
            f.height = screen_h;
            f.duration_ms = (delay_cs <= 0) ? kDefaultDelayMs : delay_cs * 10;
            f.argb = canvas;
            frames.push_back(std::move(f));

            if (disposal == 2) {
                const int y_end = std::min(screen_h, iy + ih);
                const int x_end = std::min(screen_w, ix + iw);
                for (int y = std::max(0, iy); y < y_end; ++y) {
                    const size_t row = static_cast<size_t>(y) * static_cast<size_t>(screen_w);
                    for (int x = std::max(0, ix); x < x_end; ++x) {
                        canvas[row + static_cast<size_t>(x)] = 0;
                    }
                }
            } else if (disposal == 3 && !prev_canvas.empty()) {
                canvas = prev_canvas;
            }

            disposal = 0;
            has_transparency = false;
            transparent_index = 0;
            delay_cs = 0;
            prev_canvas.clear();
        } else if (block == 0x3B) { // Trailer
            break;
        } else if (block == 0x00) {
            continue;
        } else {
            break;
        }
    }

    return frames;
}

std::vector<uint8_t> extract_best_frame_rgba(
    std::span<const Frame> frames,
    int& out_width,
    int& out_height) {
    if (frames.empty()) {
        throw std::runtime_error("Cannot extract frame from empty animation");
    }
    const Frame* best = &frames[0];
    size_t best_opaque = 0;

    for (const auto& f : frames) {
        size_t count = 0;
        for (uint32_t px : f.argb) {
            if ((px >> 24) != 0) ++count;
        }
        if (count > best_opaque) {
            best_opaque = count;
            best = &f;
        }
    }

    out_width = best->width;
    out_height = best->height;
    std::vector<uint8_t> rgba(best->argb.size() * 4);
    for (size_t i = 0; i < best->argb.size(); ++i) {
        const uint32_t c = best->argb[i];
        rgba[i * 4 + 0] = static_cast<uint8_t>((c >> 16) & 0xFFu);
        rgba[i * 4 + 1] = static_cast<uint8_t>((c >> 8) & 0xFFu);
        rgba[i * 4 + 2] = static_cast<uint8_t>(c & 0xFFu);
        rgba[i * 4 + 3] = static_cast<uint8_t>((c >> 24) & 0xFFu);
    }
    return rgba;
}

} // namespace clawd
