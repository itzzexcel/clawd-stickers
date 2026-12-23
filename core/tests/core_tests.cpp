#include "clawd_core.h"
#include "clawd_core.hpp"

#include <zlib.h>

#include <cassert>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace {

std::vector<uint8_t> pack_gif_lzw(int min_code_size, const std::vector<int>& codes) {
    const int clear = 1 << min_code_size;
    int code_size = min_code_size + 1;
    int next_code = clear + 2;
    int old_code = -1;
    uint32_t bit_buf = 0;
    int bit_count = 0;
    std::vector<uint8_t> out;

    for (int c : codes) {
        bit_buf |= (static_cast<uint32_t>(c) << bit_count);
        bit_count += code_size;
        while (bit_count >= 8) {
            out.push_back(static_cast<uint8_t>(bit_buf & 0xFFu));
            bit_buf >>= 8;
            bit_count -= 8;
        }
        if (c == clear) {
            code_size = min_code_size + 1;
            next_code = clear + 2;
            old_code = -1;
        } else if (old_code == -1) {
            old_code = c;
        } else {
            ++next_code;
            if (next_code >= (1 << code_size) && code_size < 12) ++code_size;
            old_code = c;
        }
    }
    if (bit_count > 0) out.push_back(static_cast<uint8_t>(bit_buf & 0xFFu));
    return out;
}

std::vector<uint8_t> make_test_gif() {
    std::vector<uint8_t> g;
    const char* hdr = "GIF89a";
    g.insert(g.end(), hdr, hdr + 6);
    // 2x2, GCT flag=1, 4 colors
    g.insert(g.end(), {2, 0, 2, 0, 0x91, 0, 0});
    // Colors: 0=bg, 1=coral(#DE886D), 2=black, 3=unused
    g.insert(g.end(), {0, 0, 0, 0xDE, 0x88, 0x6D, 0, 0, 0, 0, 0, 0});
    // Frame 1: disposal=2, transparent=0, delay=150ms
    g.insert(g.end(), {0x21, 0xF9, 4, 0x09, 15, 0, 0, 0});
    g.insert(g.end(), {0x2C, 0, 0, 0, 0, 2, 0, 2, 0, 0, 2});
    auto f1 = pack_gif_lzw(2, {4, 1, 0, 0, 1, 5});
    g.push_back(static_cast<uint8_t>(f1.size()));
    g.insert(g.end(), f1.begin(), f1.end());
    g.push_back(0);
    // Frame 2: disposal=2, transparent=0, delay=200ms
    g.insert(g.end(), {0x21, 0xF9, 4, 0x09, 20, 0, 0, 0});
    g.insert(g.end(), {0x2C, 0, 0, 0, 0, 2, 0, 2, 0, 0, 2});
    auto f2 = pack_gif_lzw(2, {4, 2, 2, 0, 0, 5});
    g.push_back(static_cast<uint8_t>(f2.size()));
    g.insert(g.end(), f2.begin(), f2.end());
    g.push_back(0);
    g.push_back(0x3B);
    return g;
}

std::string gunzip(const uint8_t* data, size_t size) {
    z_stream zs{};
    if (inflateInit2(&zs, 15 + 16) != Z_OK) assert(false);
    zs.next_in = const_cast<Bytef*>(data);
    zs.avail_in = static_cast<uInt>(size);
    std::string out;
    char buf[4096];
    int ret = Z_OK;
    while (ret == Z_OK) {
        zs.next_out = reinterpret_cast<Bytef*>(buf);
        zs.avail_out = sizeof(buf);
        ret = inflate(&zs, 0);
        if (out.size() < zs.total_out) {
            out.append(buf, zs.total_out - out.size());
        }
    }
    inflateEnd(&zs);
    assert(ret == Z_STREAM_END);
    return out;
}

} // namespace

int main() {
    std::printf("Testing %s\n", clawd_version());

    // 1. GIF decode test
    const auto gif = make_test_gif();
    const auto frames = clawd::decode_gif(gif);
    assert(frames.size() == 2);
    assert(frames[0].duration_ms == 150);
    assert(frames[0].argb[0] == 0xFFDE886Du);
    assert(frames[0].argb[1] == 0u);
    assert(frames[0].argb[3] == 0xFFDE886Du);
    assert(frames[1].duration_ms == 200);
    assert(frames[1].argb[0] == 0xFF000000u);
    assert(frames[1].argb[3] == 0u); // disposed
    std::puts("  [PASS] GIF89a decode (LZW + transparency + disposal=2)");

    // 2. libwebp WebPAnimEncoder test via C ABI
    ClawdBuffer webp_buf{};
    int rc = clawd_gif_to_webp(gif.data(), gif.size(), &webp_buf);
    assert(rc == 0);
    assert(webp_buf.data != nullptr && webp_buf.size > 40 && webp_buf.size < 500000);
    assert(std::memcmp(webp_buf.data, "RIFF", 4) == 0);
    assert(std::memcmp(webp_buf.data + 8, "WEBP", 4) == 0);
    assert(std::memcmp(webp_buf.data + 12, "VP8X", 4) == 0);
    std::printf("  [PASS] libwebp animated WebP (%zu bytes)\n", webp_buf.size);
    clawd_free(&webp_buf);

    // 3. TGS vector Lottie + zlib gzip test via C ABI
    ClawdBuffer tgs_buf{};
    rc = clawd_gif_to_tgs(gif.data(), gif.size(), &tgs_buf);
    assert(rc == 0);
    assert(tgs_buf.data != nullptr && tgs_buf.size > 20 && tgs_buf.size < 64000);
    const std::string json = gunzip(tgs_buf.data, tgs_buf.size);
    assert(json.find("\"tgs\":1") != std::string::npos);
    assert(json.find("\"fr\":60") != std::string::npos);
    assert(json.find("\"w\":512") != std::string::npos);
    std::printf("  [PASS] TGS vector Lottie gzip (%zu bytes -> %zu bytes JSON)\n",
                tgs_buf.size, json.size());
    clawd_free(&tgs_buf);

    // 4. Best frame RGBA test
    int bw = 0, bh = 0;
    ClawdBuffer rgba_buf{};
    rc = clawd_gif_best_frame_rgba(gif.data(), gif.size(), &bw, &bh, &rgba_buf);
    assert(rc == 0 && bw == 2 && bh == 2 && rgba_buf.size == 16);
    clawd_free(&rgba_buf);
    std::puts("  [PASS] Best frame RGBA extraction");

    std::puts("All clawd-core C++20 tests passed!");
    return 0;
}
