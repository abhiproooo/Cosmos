#pragma once

#include <cstdint>
#include <vector>

/** Minimal GIF89a writer: takes concatenated RGBA frames, writes a looping GIF. */
bool writeGif(const char* path,
              const std::vector<uint8_t>& rgba,
              int width, int height,
              int frameCount,
              int delayCentiseconds);
