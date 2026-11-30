#include "gif_encoder.h"

#include <cstdio>
#include <cstdint>
#include <algorithm>
#include <unordered_map>
#include <vector>

namespace {

struct BitWriter {
    std::vector<uint8_t> out;
    uint32_t buffer = 0;
    int bits = 0;

    void put(int code, int size) {
        buffer |= static_cast<uint32_t>(code) << bits;
        bits += size;
        while (bits >= 8) {
            out.push_back(static_cast<uint8_t>(buffer & 0xFFu));
            buffer >>= 8;
            bits -= 8;
        }
    }
    void flush() {
        if (bits > 0) {
            out.push_back(static_cast<uint8_t>(buffer & 0xFFu));
            buffer = 0;
            bits = 0;
        }
    }
};

std::vector<uint8_t> lzw(const std::vector<uint8_t>& pixels) {
    constexpr int kClear = 256;
    constexpr int kEnd = 257;
    int codeSize = 9;
    int nextCode = 258;
    std::unordered_map<int, int> dict;
    dict.reserve(4096);

    BitWriter bw;
    bw.put(kClear, codeSize);
    if (pixels.empty()) {
        bw.put(kEnd, codeSize);
        bw.flush();
        return bw.out;
    }

    int prefix = pixels[0];
    for (size_t i = 1; i < pixels.size(); ++i) {
        const int byte = pixels[i];
        const int key = (prefix << 8) | byte;
        auto it = dict.find(key);
        if (it != dict.end()) {
            prefix = it->second;
            continue;
        }
        bw.put(prefix, codeSize);
        if (nextCode < 4096) {
            dict[key] = nextCode++;
            if (nextCode == (1 << codeSize) && codeSize < 12) {
                ++codeSize;
            }
        } else {
            bw.put(kClear, codeSize);
            dict.clear();
            codeSize = 9;
            nextCode = 258;
        }
        prefix = byte;
    }
    bw.put(prefix, codeSize);
    bw.put(kEnd, codeSize);
    bw.flush();
    return bw.out;
}

void le16(std::vector<uint8_t>& v, int x) {
    v.push_back(static_cast<uint8_t>(x & 0xFF));
    v.push_back(static_cast<uint8_t>((x >> 8) & 0xFF));
}

}  // namespace

bool writeGif(const char* path,
              const std::vector<uint8_t>& rgba,
              int width, int height,
              int frameCount,
              int delayCentiseconds) {
    if (path == nullptr || width <= 0 || height <= 0 || frameCount <= 0) {
        return false;
    }
    const size_t frameBytes = static_cast<size_t>(width) * height * 4;
    if (rgba.size() < frameBytes * static_cast<size_t>(frameCount)) {
        return false;
    }

    FILE* f = std::fopen(path, "wb");
    if (f == nullptr) {
        return false;
    }

    std::vector<uint8_t> head;
    const char sig[] = "GIF89a";
    head.insert(head.end(), sig, sig + 6);
    le16(head, width);
    le16(head, height);
    head.push_back(0xF7);  // global palette, 256 entries
    head.push_back(0);
    head.push_back(0);
    for (int i = 0; i < 256; ++i) {
        head.push_back(static_cast<uint8_t>(((i >> 5) & 7) * 255 / 7));
        head.push_back(static_cast<uint8_t>(((i >> 2) & 7) * 255 / 7));
        head.push_back(static_cast<uint8_t>((i & 3) * 255 / 3));
    }
    const uint8_t netscape[] = {0x21, 0xFF, 0x0B, 'N','E','T','S','C','A','P','E',
                                '2','.', '0', 0x03, 0x01, 0x00, 0x00, 0x00};
    head.insert(head.end(), netscape, netscape + sizeof(netscape));
    std::fwrite(head.data(), 1, head.size(), f);

    for (int fr = 0; fr < frameCount; ++fr) {
        std::vector<uint8_t> pixels(static_cast<size_t>(width) * height);
        const uint8_t* src = rgba.data() + frameBytes * fr;
        for (int y = height - 1; y >= 0; --y) {  // GL rows are bottom-up
            const uint8_t* row = src + static_cast<size_t>(y) * width * 4;
            size_t dst = static_cast<size_t>(height - 1 - y) * width;
            for (int x = 0; x < width; ++x) {
                const uint8_t a = row[x * 4 + 3];
                const int r = (row[x * 4] * a + 255 * (255 - a)) / 255;
                const int g = (row[x * 4 + 1] * a + 255 * (255 - a)) / 255;
                const int b = (row[x * 4 + 2] * a + 255 * (255 - a)) / 255;
                pixels[dst + x] = static_cast<uint8_t>(((r >> 5) << 5) |
                                                      ((g >> 5) << 2) | (b >> 6));
            }
        }
        std::vector<uint8_t> frame;
        frame.push_back(0x21); frame.push_back(0xF9); frame.push_back(0x04);
        frame.push_back(0x08);  // disposal = restore to background
        le16(frame, delayCentiseconds);
        frame.push_back(0); frame.push_back(0);  // transparent index, terminator
        frame.push_back(0x2C);
        le16(frame, 0); le16(frame, 0);
        le16(frame, width); le16(frame, height);
        frame.push_back(0);
        frame.push_back(8);  // LZW minimum code size
        const std::vector<uint8_t> compressed = lzw(pixels);
        size_t pos = 0;
        while (pos < compressed.size()) {
            const size_t chunk = std::min<size_t>(255, compressed.size() - pos);
            frame.push_back(static_cast<uint8_t>(chunk));
            frame.insert(frame.end(), compressed.begin() + pos,
                         compressed.begin() + pos + chunk);
            pos += chunk;
        }
        frame.push_back(0);
        std::fwrite(frame.data(), 1, frame.size(), f);
    }
    std::fputc(0x3B, f);
    return std::fclose(f) == 0;
}
