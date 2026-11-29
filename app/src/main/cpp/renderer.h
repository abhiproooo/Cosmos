#pragma once

#include <GLES3/gl3.h>

/**
 * Phase 1 renderer: draws the paper surface as one transformed quad.
 *
 * This is deliberately a narrow interface — a future Skia-backed renderer can
 * implement the same draw() without the canvas or camera code changing.
 */
class Renderer {
public:
    bool init();
    void shutdown();
    /** Drops handles without GL calls; use when the context is being destroyed. */
    void forget();
    bool ready() const { return program_ != 0; }

    void draw(int screenWidth, int screenHeight,
              float paperWidth, float paperHeight,
              float scale, float angle,
              float centerX, float centerY);

private:
    GLuint program_ = 0;
    GLuint vbo_ = 0;
    GLint uPaperSize_ = -1;
    GLint uScale_ = -1;
    GLint uAngle_ = -1;
    GLint uCenter_ = -1;
    GLint uScreen_ = -1;
    GLint uColor_ = -1;
};
