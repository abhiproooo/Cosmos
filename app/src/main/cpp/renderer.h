#pragma once

#include <GLES3/gl3.h>

#include <vector>

#include "document.h"
#include "stroke_mesh.h"

/**
 * Thin GLES 3.0 renderer: paper quad first, then vector ink on top.
 *
 * Everything is a pure function of (camera, document). No animation, no state
 * that survives a frame, so an idle canvas costs nothing.
 */
class Renderer {
public:
    /** Non-zero when part of the pipeline could not be created. */
    enum Error {
        kErrorNone = 0,
        kErrorPaperShader = 1,
        kErrorInkShader = 2,
    };

    bool init();
    void shutdown();

    /**
     * Diagnostics for the editor chrome. A missing pass degrades the picture,
     * it never blanks it: paper without ink still shows the page.
     */
    int lastError() const { return lastError_; }

    /** Brush tip hardness: 0 = soft edge, 1 = crisp edge. */
    void setHardness(float hardness) { hardness_ = hardness; }

    /** 3D camera: focal distance and orbit angles (radians). */
    void setCamera3D(float distance, float yaw, float pitch) {
        cameraDistance_ = distance;
        yaw_ = yaw;
        pitch_ = pitch;
    }

    /** Called when the EGL context is about to be lost; drops GL handles. */
    void forget();

    void draw(int screenWidth, int screenHeight,
              float paperWidth, float paperHeight,
              float scale, float angle, float centerX, float centerY,
              const cosmos::Document& document,
              const cosmos::Stroke* overlay);

    /** Thin camera-visibility rectangle on the cream workspace. */
    void drawCameraFrame(int screenWidth, int screenHeight,
                         float paperWidth, float paperHeight,
                         float scale, float angle, float centerX, float centerY);

    /** Render one frame offscreen to RGBA pixels (for GIF export). */
    bool renderFrame(int width, int height, const cosmos::Document& document,
                     std::vector<uint8_t>& rgba);

    /** Visible vector anchors and Bezier handles, drawn on top of the ink. */
    void drawAnchors(int screenWidth, int screenHeight,
                     float paperWidth, float paperHeight,
                     float scale, float angle, float centerX, float centerY,
                     const std::vector<cosmos::InkVertex>& vertices);

private:
    void drawPaper(int screenWidth, int screenHeight,
                   float paperWidth, float paperHeight,
                   float scale, float angle, float centerX, float centerY);
    void drawInk(const cosmos::Document& document,
                 const cosmos::Stroke* overlay,
                 int screenWidth, int screenHeight,
                 float paperWidth, float paperHeight,
                 float scale, float angle, float centerX, float centerY);
    void setInkLayerUniforms(float z, float rotX, float rotY);
    void setFillLayerUniforms(float z, float rotX, float rotY);

    void drawStroke(const cosmos::Stroke& stroke,
                    int screenWidth, int screenHeight,
                    float paperWidth, float paperHeight,
                    float scale, float angle, float centerX, float centerY,
                    float z, float rotX, float rotY);

    GLuint paperProgram_ = 0;
    GLuint paperVbo_ = 0;
    GLint uPaperSize_ = -1;
    GLint uScale_ = -1;
    GLint uAngle_ = -1;
    GLint uCenter_ = -1;
    GLint uScreen_ = -1;
    GLint uColor_ = -1;

    GLuint inkProgram_ = 0;
    GLuint inkVbo_ = 0;
    GLint iuPaperSize_ = -1;
    GLint iuScale_ = -1;
    GLint iuAngle_ = -1;
    GLint iuCenter_ = -1;
    GLint iuScreen_ = -1;
    GLint iuColor_ = -1;
    GLint iuHardness_ = -1;
    GLint iuZ_ = -1;
    GLint iuRotX_ = -1;
    GLint iuRotY_ = -1;
    GLint iuCameraDistance_ = -1;
    GLint iuYaw_ = -1;
    GLint iuPitch_ = -1;

    GLuint fillProgram_ = 0;
    GLint fuPaperSize_ = -1;
    GLint fuScale_ = -1;
    GLint fuAngle_ = -1;
    GLint fuCenter_ = -1;
    GLint fuScreen_ = -1;
    GLint fuColor_ = -1;
    GLint fuZ_ = -1;
    GLint fuRotX_ = -1;
    GLint fuRotY_ = -1;
    GLint fuCameraDistance_ = -1;
    GLint fuYaw_ = -1;
    GLint fuPitch_ = -1;

    std::vector<cosmos::InkVertex> scratch_;
    size_t inkCapacity_ = 0;
    int lastError_ = kErrorNone;
    float hardness_ = 0.75f;
    float cameraDistance_ = 2400.0f;
    float yaw_ = 0.0f;
    float pitch_ = 0.0f;
};
