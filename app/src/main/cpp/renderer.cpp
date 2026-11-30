#include "renderer.h"

#include <android/log.h>

#define LOG_TAG "Cosmos"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr char kPaperVertexShader[] = R"GLSL(#version 300 es
layout(location = 0) in vec2 aPos;

uniform vec2  uPaperSize;
uniform float uScale;
uniform float uAngle;
uniform vec2  uCenter;
uniform vec2  uScreen;

out vec2 vUV;

void main() {
    // Paper space, centred on the paper, then scale -> rotate -> translate.
    vec2 local = (aPos - 0.5) * uPaperSize * uScale;
    float c = cos(uAngle);
    float s = sin(uAngle);
    vec2 rotated = vec2(local.x * c - local.y * s,
                        local.x * s + local.y * c);
    vec2 screen = rotated + uCenter;

    vec2 clip = vec2(screen.x / uScreen.x * 2.0 - 1.0,
                     1.0 - screen.y / uScreen.y * 2.0);
    gl_Position = vec4(clip, 0.0, 1.0);
    vUV = aPos * uPaperSize;
}
)GLSL";

constexpr char kPaperFragmentShader[] = R"GLSL(#version 300 es
precision highp float;

in vec2 vUV;

uniform vec4 uColor;
uniform vec2 uPaperSize;

out vec4 fragColor;

void main() {
    // Grid every 120 paper pixels, kept ~1 screen pixel wide at any zoom.
    vec2 p = vUV / 120.0;
    vec2 f = abs(fract(p) - 0.5);
    vec2 w = fwidth(p) * 1.25;
    // GLSL ES 3.00 only has the genType/genType/genType overload: the edges
    // must be vectors, a scalar edge does not compile on real drivers.
    vec2 l = smoothstep(vec2(0.5) - w, vec2(0.5), f);
    float grid = max(l.x, l.y);

    vec3 base    = uColor.rgb;
    vec3 lineCol = vec3(0.70, 0.73, 0.80);
    vec3 col     = mix(base, lineCol, grid * 0.45);

    // Crisp paper border so the canvas bounds are visible.
    vec2 e = min(vUV, uPaperSize - vUV);
    float edge = 1.0 - smoothstep(0.0, 2.5, min(e.x, e.y));
    col = mix(col, vec3(0.25, 0.50, 0.85), edge);

    fragColor = vec4(col, uColor.a);
}
)GLSL";

constexpr char kInkVertexShader[] = R"GLSL(#version 300 es
layout(location = 0) in vec2 aPos;      // paper pixels
layout(location = 1) in vec2 aOffset;   // x = signed offset, y = half width

uniform vec2  uPaperSize;
uniform float uScale;
uniform float uAngle;
uniform vec2  uCenter;
uniform vec2  uScreen;
uniform float uZ;
uniform float uRotX;
uniform float uRotY;
uniform float uCameraDistance;
uniform float uYaw;
uniform float uPitch;

out vec2 vOffset;

// Moho-style 3D working area: tilt the layer plane in Z, orbit the camera,
// then apply a perspective divide before the 2D workspace roll.
vec3 project(vec2 paper) {
    vec3 p = vec3(paper.x - uPaperSize.x * 0.5,
                  paper.y - uPaperSize.y * 0.5, uZ);
    float cx = cos(uRotX), sx = sin(uRotX);
    p = vec3(p.x, p.y * cx - p.z * sx, p.y * sx + p.z * cx);
    float cy = cos(uRotY), sy = sin(uRotY);
    p = vec3(p.x * cy + p.z * sy, p.y, -p.x * sy + p.z * cy);
    float ca = cos(uYaw), sa = sin(uYaw);
    p = vec3(p.x * ca + p.z * sa, p.y, -p.x * sa + p.z * ca);
    float cb = cos(uPitch), sb = sin(uPitch);
    p = vec3(p.x, p.y * cb - p.z * sb, p.y * sb + p.z * cb);

    float denom = max(uCameraDistance - p.z, 200.0);
    float persp = uCameraDistance / denom;
    vec2 local = vec2(p.x, p.y) * uScale * persp;
    float c = cos(uAngle);
    float s = sin(uAngle);
    vec2 rotated = vec2(local.x * c - local.y * s,
                        local.x * s + local.y * c);
    return vec3(rotated + uCenter, persp);
}

void main() {
    vec3 pr = project(aPos);
    vec2 clip = vec2(pr.x / uScreen.x * 2.0 - 1.0,
                     1.0 - pr.y / uScreen.y * 2.0);
    gl_Position = vec4(clip, 0.0, 1.0);
    vOffset = aOffset * pr.z;
}
)GLSL";

constexpr char kInkFragmentShader[] = R"GLSL(#version 300 es
precision highp float;

in vec2 vOffset;

uniform vec4 uColor;
uniform float uHardness;

out vec4 fragColor;

void main() {
    float distance = abs(vOffset.x);
    float halfWidth = vOffset.y;
    if (halfWidth <= 0.0001) {
        discard;
    }
    // ~1 screen pixel of anti-aliasing; hardness sharpens or softens it.
    float aa = max(fwidth(distance) * (1.55 - 0.95 * uHardness), 0.0001);
    float alpha = 1.0 - smoothstep(halfWidth - aa, halfWidth + aa, distance);
    if (alpha <= 0.002) {
        discard;
    }
    fragColor = vec4(uColor.rgb, uColor.a * alpha);
}
)GLSL";

constexpr char kFillVertexShader[] = R"GLSL(#version 300 es
layout(location = 0) in vec2 aPos;

uniform vec2  uPaperSize;
uniform float uScale;
uniform float uAngle;
uniform vec2  uCenter;
uniform vec2  uScreen;
uniform float uZ;
uniform float uRotX;
uniform float uRotY;
uniform float uCameraDistance;
uniform float uYaw;
uniform float uPitch;

void main() {
    vec3 p = vec3(aPos.x - uPaperSize.x * 0.5,
                  aPos.y - uPaperSize.y * 0.5, uZ);
    float cx = cos(uRotX), sx = sin(uRotX);
    p = vec3(p.x, p.y * cx - p.z * sx, p.y * sx + p.z * cx);
    float cy = cos(uRotY), sy = sin(uRotY);
    p = vec3(p.x * cy + p.z * sy, p.y, -p.x * sy + p.z * cy);
    float ca = cos(uYaw), sa = sin(uYaw);
    p = vec3(p.x * ca + p.z * sa, p.y, -p.x * sa + p.z * ca);
    float cb = cos(uPitch), sb = sin(uPitch);
    p = vec3(p.x, p.y * cb - p.z * sb, p.y * sb + p.z * cb);
    float denom = max(uCameraDistance - p.z, 200.0);
    vec2 local = vec2(p.x, p.y) * uScale * (uCameraDistance / denom);
    float c = cos(uAngle);
    float s = sin(uAngle);
    vec2 screen = vec2(local.x * c - local.y * s,
                       local.x * s + local.y * c) + uCenter;
    gl_Position = vec4(screen.x / uScreen.x * 2.0 - 1.0,
                       1.0 - screen.y / uScreen.y * 2.0, 0.0, 1.0);
}
)GLSL";

constexpr char kFillFragmentShader[] = R"GLSL(#version 300 es
precision highp float;

uniform vec4 uColor;

out vec4 fragColor;

void main() {
    fragColor = uColor;
}
)GLSL";

GLuint compileShader(GLenum type, const char* source) {
    GLuint shader = glCreateShader(type);
    if (shader == 0) {
        LOGE("glCreateShader failed");
        return 0;
    }
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);

    GLint ok = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (ok != GL_TRUE) {
        char log[1024] = {0};
        glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
        LOGE("shader compile failed: %s", log);
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

GLuint linkProgram(const char* vertexSource, const char* fragmentSource) {
    GLuint vertex = compileShader(GL_VERTEX_SHADER, vertexSource);
    GLuint fragment = compileShader(GL_FRAGMENT_SHADER, fragmentSource);
    if (vertex == 0 || fragment == 0) {
        if (vertex != 0) glDeleteShader(vertex);
        if (fragment != 0) glDeleteShader(fragment);
        return 0;
    }

    GLuint program = glCreateProgram();
    glAttachShader(program, vertex);
    glAttachShader(program, fragment);
    glLinkProgram(program);
    glDeleteShader(vertex);
    glDeleteShader(fragment);

    GLint ok = 0;
    glGetProgramiv(program, GL_LINK_STATUS, &ok);
    if (ok != GL_TRUE) {
        char log[1024] = {0};
        glGetProgramInfoLog(program, sizeof(log), nullptr, log);
        LOGE("program link failed: %s", log);
        glDeleteProgram(program);
        return 0;
    }
    return program;
}

}  // namespace

bool Renderer::init() {
    lastError_ = kErrorNone;

    if (paperProgram_ == 0) {
        paperProgram_ = linkProgram(kPaperVertexShader, kPaperFragmentShader);
    }
    if (inkProgram_ == 0) {
        inkProgram_ = linkProgram(kInkVertexShader, kInkFragmentShader);
    }
    if (fillProgram_ == 0) {
        fillProgram_ = linkProgram(kFillVertexShader, kFillFragmentShader);
        if (fillProgram_ == 0) {
            // Filled shapes degrade to outlines; drawing still works.
            LOGE("fill shader unavailable, solid fills disabled");
        }
    }

    if (paperProgram_ == 0) {
        lastError_ = kErrorPaperShader;
    } else if (inkProgram_ == 0) {
        lastError_ = kErrorInkShader;
    }

    if (paperProgram_ != 0) {
        uPaperSize_ = glGetUniformLocation(paperProgram_, "uPaperSize");
        uScale_ = glGetUniformLocation(paperProgram_, "uScale");
        uAngle_ = glGetUniformLocation(paperProgram_, "uAngle");
        uCenter_ = glGetUniformLocation(paperProgram_, "uCenter");
        uScreen_ = glGetUniformLocation(paperProgram_, "uScreen");
        uColor_ = glGetUniformLocation(paperProgram_, "uColor");
    }

    if (inkProgram_ != 0) {
        iuPaperSize_ = glGetUniformLocation(inkProgram_, "uPaperSize");
        iuScale_ = glGetUniformLocation(inkProgram_, "uScale");
        iuAngle_ = glGetUniformLocation(inkProgram_, "uAngle");
        iuCenter_ = glGetUniformLocation(inkProgram_, "uCenter");
        iuScreen_ = glGetUniformLocation(inkProgram_, "uScreen");
        iuColor_ = glGetUniformLocation(inkProgram_, "uColor");
        iuHardness_ = glGetUniformLocation(inkProgram_, "uHardness");
        iuZ_ = glGetUniformLocation(inkProgram_, "uZ");
        iuRotX_ = glGetUniformLocation(inkProgram_, "uRotX");
        iuRotY_ = glGetUniformLocation(inkProgram_, "uRotY");
        iuCameraDistance_ = glGetUniformLocation(inkProgram_, "uCameraDistance");
        iuYaw_ = glGetUniformLocation(inkProgram_, "uYaw");
        iuPitch_ = glGetUniformLocation(inkProgram_, "uPitch");
    }

    if (fillProgram_ != 0) {
        fuPaperSize_ = glGetUniformLocation(fillProgram_, "uPaperSize");
        fuScale_ = glGetUniformLocation(fillProgram_, "uScale");
        fuAngle_ = glGetUniformLocation(fillProgram_, "uAngle");
        fuCenter_ = glGetUniformLocation(fillProgram_, "uCenter");
        fuScreen_ = glGetUniformLocation(fillProgram_, "uScreen");
        fuColor_ = glGetUniformLocation(fillProgram_, "uColor");
        fuZ_ = glGetUniformLocation(fillProgram_, "uZ");
        fuRotX_ = glGetUniformLocation(fillProgram_, "uRotX");
        fuRotY_ = glGetUniformLocation(fillProgram_, "uRotY");
        fuCameraDistance_ = glGetUniformLocation(fillProgram_, "uCameraDistance");
        fuYaw_ = glGetUniformLocation(fillProgram_, "uYaw");
        fuPitch_ = glGetUniformLocation(fillProgram_, "uPitch");
    }

    // Unit quad in [0,1]^2, drawn as a triangle strip.
    if (paperVbo_ == 0) {
        static const GLfloat vertices[] = {
            0.0f, 0.0f,
            1.0f, 0.0f,
            0.0f, 1.0f,
            1.0f, 1.0f,
        };
        glGenBuffers(1, &paperVbo_);
        glBindBuffer(GL_ARRAY_BUFFER, paperVbo_);
        glBufferData(GL_ARRAY_BUFFER, sizeof(vertices), vertices, GL_STATIC_DRAW);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
    }

    if (inkVbo_ == 0) {
        glGenBuffers(1, &inkVbo_);
    }

    if (lastError_ == kErrorNone) {
        LOGI("renderer ready");
    } else {
        LOGE("renderer degraded, error=%d", lastError_);
    }
    // A missing pass is a degraded picture, not a black screen.
    return lastError_ == kErrorNone;
}

void Renderer::shutdown() {
    if (paperVbo_ != 0) {
        glDeleteBuffers(1, &paperVbo_);
        paperVbo_ = 0;
    }
    if (inkVbo_ != 0) {
        glDeleteBuffers(1, &inkVbo_);
        inkVbo_ = 0;
    }
    if (paperProgram_ != 0) {
        glDeleteProgram(paperProgram_);
        paperProgram_ = 0;
    }
    if (inkProgram_ != 0) {
        glDeleteProgram(inkProgram_);
        inkProgram_ = 0;
    }
    if (fillProgram_ != 0) {
        glDeleteProgram(fillProgram_);
        fillProgram_ = 0;
    }
    inkCapacity_ = 0;
}

void Renderer::forget() {
    paperProgram_ = 0;
    inkProgram_ = 0;
    fillProgram_ = 0;
    paperVbo_ = 0;
    inkVbo_ = 0;
    inkCapacity_ = 0;
    lastError_ = kErrorNone;
}

void Renderer::draw(int screenWidth, int screenHeight,
                    float paperWidth, float paperHeight,
                    float scale, float angle, float centerX, float centerY,
                    const cosmos::Document& document,
                    const cosmos::Stroke* overlay) {
    if (screenWidth <= 0 || screenHeight <= 0) {
        return;
    }

    glViewport(0, 0, screenWidth, screenHeight);
    glDisable(GL_DEPTH_TEST);

    if (paperProgram_ != 0) {
        glClearColor(0.94f, 0.93f, 0.87f, 1.0f);
    } else {
        // No paper pass: still show a page-coloured field so the canvas is
        // never indistinguishable from a dead surface.
        glClearColor(0.985f, 0.982f, 0.972f, 1.0f);
    }
    glClear(GL_COLOR_BUFFER_BIT);

    // Moho shows the working area, not a white paper rectangle: a thin blue
    // camera frame marks the visible region of the project.
    drawCameraFrame(screenWidth, screenHeight, paperWidth, paperHeight,
                    scale, angle, centerX, centerY);
    if (inkProgram_ != 0) {
        drawInk(document, overlay, screenWidth, screenHeight,
                paperWidth, paperHeight, scale, angle, centerX, centerY);
    }
}

void Renderer::drawPaper(int screenWidth, int screenHeight,
                         float paperWidth, float paperHeight,
                         float scale, float angle, float centerX, float centerY) {
    glDisable(GL_BLEND);
    glUseProgram(paperProgram_);
    glUniform2f(uPaperSize_, paperWidth, paperHeight);
    glUniform1f(uScale_, scale);
    glUniform1f(uAngle_, angle);
    glUniform2f(uCenter_, centerX, centerY);
    glUniform2f(uScreen_, static_cast<float>(screenWidth), static_cast<float>(screenHeight));
    glUniform4f(uColor_, 0.965f, 0.955f, 0.900f, 1.0f);

    glBindBuffer(GL_ARRAY_BUFFER, paperVbo_);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, nullptr);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glDisableVertexAttribArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glUseProgram(0);
}

void Renderer::drawInk(const cosmos::Document& document,
                       const cosmos::Stroke* overlay,
                       int screenWidth, int screenHeight,
                       float paperWidth, float paperHeight,
                       float scale, float angle, float centerX, float centerY) {
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);

    glUseProgram(inkProgram_);
    glUniform2f(iuPaperSize_, paperWidth, paperHeight);
    glUniform1f(iuHardness_, hardness_);
    glUniform1f(iuScale_, scale);
    glUniform1f(iuAngle_, angle);
    glUniform2f(iuCenter_, centerX, centerY);
    glUniform2f(iuScreen_, static_cast<float>(screenWidth), static_cast<float>(screenHeight));
    glBindBuffer(GL_ARRAY_BUFFER, inkVbo_);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);

    // Frame-by-frame: only the current frame's cels are composited.
    const cosmos::Layer& layer = document.activeLayer();
    setInkLayerUniforms(layer.z, layer.rotX, layer.rotY);
    for (const auto& stroke : document.activeStrokes()) {
        drawStroke(stroke, screenWidth, screenHeight,
                   paperWidth, paperHeight, scale, angle, centerX, centerY,
                   layer.z, layer.rotX, layer.rotY);
    }
    if (overlay != nullptr) {
        setInkLayerUniforms(0.0f, 0.0f, 0.0f);
        drawStroke(*overlay, screenWidth, screenHeight,
                   paperWidth, paperHeight, scale, angle, centerX, centerY,
                   0.0f, 0.0f, 0.0f);
    }

    glDisableVertexAttribArray(0);
    glDisableVertexAttribArray(1);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glUseProgram(0);
    glDisable(GL_BLEND);
}

void Renderer::setInkLayerUniforms(float z, float rotX, float rotY) {
    glUniform1f(iuZ_, z);
    glUniform1f(iuRotX_, rotX);
    glUniform1f(iuRotY_, rotY);
    glUniform1f(iuCameraDistance_, cameraDistance_);
    glUniform1f(iuYaw_, yaw_);
    glUniform1f(iuPitch_, pitch_);
}

void Renderer::setFillLayerUniforms(float z, float rotX, float rotY) {
    glUniform1f(fuZ_, z);
    glUniform1f(fuRotX_, rotX);
    glUniform1f(fuRotY_, rotY);
    glUniform1f(fuCameraDistance_, cameraDistance_);
    glUniform1f(fuYaw_, yaw_);
    glUniform1f(fuPitch_, pitch_);
}

bool Renderer::renderFrame(int width, int height,
                           const cosmos::Document& document,
                           std::vector<uint8_t>& rgba) {
    if (inkProgram_ == 0 || width <= 0 || height <= 0) {
        return false;
    }
    GLuint texture = 0;
    GLuint framebuffer = 0;
    glGenTextures(1, &texture);
    glBindTexture(GL_TEXTURE_2D, texture);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0,
                 GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glGenFramebuffers(1, &framebuffer);
    glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                           GL_TEXTURE_2D, texture, 0);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glDeleteFramebuffers(1, &framebuffer);
        glDeleteTextures(1, &texture);
        return false;
    }

    glViewport(0, 0, width, height);
    glDisable(GL_DEPTH_TEST);
    glClearColor(1.0f, 1.0f, 1.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);
    setInkLayerUniforms(document.activeLayer().z,
                        document.activeLayer().rotX,
                        document.activeLayer().rotY);
    drawInk(document, nullptr, width, height,
            document.width, document.height,
            1.0f, 0.0f, width * 0.5f, height * 0.5f);

    rgba.resize(static_cast<size_t>(width) * height * 4);
    glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, rgba.data());

    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDeleteFramebuffers(1, &framebuffer);
    glDeleteTextures(1, &texture);
    glBindTexture(GL_TEXTURE_2D, 0);
    return true;
}

void Renderer::drawCameraFrame(int screenWidth, int screenHeight,
                               float paperWidth, float paperHeight,
                               float scale, float angle, float centerX, float centerY) {
    if (fillProgram_ == 0) {
        return;
    }
    const float t = 1.5f / std::max(scale, 0.02f);
    const float left = -paperWidth * 0.5f;
    const float right = paperWidth * 0.5f;
    const float top = -paperHeight * 0.5f;
    const float bottom = paperHeight * 0.5f;

    std::vector<cosmos::InkVertex> verts;
    auto rect = [&](float x0, float y0, float x1, float y1) {
        verts.push_back({x0, y0, 0.0f, 0.0f});
        verts.push_back({x1, y0, 0.0f, 0.0f});
        verts.push_back({x1, y1, 0.0f, 0.0f});
        verts.push_back({x0, y0, 0.0f, 0.0f});
        verts.push_back({x1, y1, 0.0f, 0.0f});
        verts.push_back({x0, y1, 0.0f, 0.0f});
    };
    rect(left, top, right, top + t);
    rect(left, bottom - t, right, bottom);
    rect(left, top, left + t, bottom);
    rect(right - t, top, right, bottom);

    glBindBuffer(GL_ARRAY_BUFFER, inkVbo_);
    glBufferData(GL_ARRAY_BUFFER,
                 static_cast<GLsizeiptr>(verts.size() * sizeof(cosmos::InkVertex)),
                 verts.data(), GL_STREAM_DRAW);
    glUseProgram(fillProgram_);
    glUniform2f(fuPaperSize_, paperWidth, paperHeight);
    glUniform1f(fuScale_, scale);
    glUniform1f(fuAngle_, angle);
    glUniform2f(fuCenter_, centerX, centerY);
    glUniform2f(fuScreen_, static_cast<float>(screenWidth),
                static_cast<float>(screenHeight));
    setFillLayerUniforms(0.0f, 0.0f, 0.0f);
    glUniform4f(fuColor_, 0.30f, 0.48f, 0.82f, 0.85f);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE,
                          static_cast<GLsizei>(sizeof(cosmos::InkVertex)),
                          reinterpret_cast<const void*>(0));
    glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(verts.size()));
    glDisableVertexAttribArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glUseProgram(0);
}

void Renderer::drawAnchors(int screenWidth, int screenHeight,
                           float paperWidth, float paperHeight,
                           float scale, float angle, float centerX, float centerY,
                           const std::vector<cosmos::InkVertex>& vertices) {
    if (fillProgram_ == 0 || vertices.empty()) {
        return;
    }
    const size_t bytes = vertices.size() * sizeof(cosmos::InkVertex);
    glBindBuffer(GL_ARRAY_BUFFER, inkVbo_);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(bytes),
                 vertices.data(), GL_STREAM_DRAW);

    glUseProgram(fillProgram_);
    glUniform2f(fuPaperSize_, paperWidth, paperHeight);
    glUniform1f(fuScale_, scale);
    glUniform1f(fuAngle_, angle);
    glUniform2f(fuCenter_, centerX, centerY);
    glUniform2f(fuScreen_, static_cast<float>(screenWidth),
                static_cast<float>(screenHeight));
    setFillLayerUniforms(0.0f, 0.0f, 0.0f);
    glUniform4f(fuColor_, 0.96f, 0.20f, 0.36f, 1.0f);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE,
                          static_cast<GLsizei>(sizeof(cosmos::InkVertex)),
                          reinterpret_cast<const void*>(0));
    glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(vertices.size()));
    glDisableVertexAttribArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glUseProgram(0);
}

void Renderer::drawStroke(const cosmos::Stroke& stroke,
                          int screenWidth, int screenHeight,
                          float paperWidth, float paperHeight,
                          float scale, float angle, float centerX, float centerY,
                          float z, float rotX, float rotY) {

    if (fillProgram_ != 0 && stroke.filled && stroke.closed && stroke.points.size() >= 3) {
        std::vector<cosmos::InkVertex> outline;
        cosmos::buildStrokeOutline(stroke, outline);
        if (outline.size() >= 3) {
            const size_t outlineBytes = outline.size() * sizeof(cosmos::InkVertex);
            glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(outlineBytes),
                         outline.data(), GL_STREAM_DRAW);
            glUseProgram(fillProgram_);
            setFillLayerUniforms(z, rotX, rotY);
            glUniform2f(fuPaperSize_, paperWidth, paperHeight);
            glUniform1f(fuScale_, scale);
            glUniform1f(fuAngle_, angle);
            glUniform2f(fuCenter_, centerX, centerY);
            glUniform2f(fuScreen_, static_cast<float>(screenWidth),
                        static_cast<float>(screenHeight));
            const float fa = static_cast<float>((stroke.fillColor >> 24) & 0xFFu) / 255.0f;
            const float fr = static_cast<float>((stroke.fillColor >> 16) & 0xFFu) / 255.0f;
            const float fg = static_cast<float>((stroke.fillColor >> 8) & 0xFFu) / 255.0f;
            const float fb = static_cast<float>(stroke.fillColor & 0xFFu) / 255.0f;
            glUniform4f(fuColor_, fr, fg, fb, fa * stroke.opacity);
            glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE,
                                  static_cast<GLsizei>(sizeof(cosmos::InkVertex)),
                                  reinterpret_cast<const void*>(0));
            glDrawArrays(GL_TRIANGLE_FAN, 0, static_cast<GLsizei>(outline.size()));
            glUseProgram(inkProgram_);
        }
    }

    // Moho keeps the vector path visible in the editor even when the Stroke
    // style checkbox is off; only the rendered outline is suppressed. Draw a
    // thin neutral guide line in that case.
    cosmos::Stroke ink = stroke;
    uint32_t inkColor = stroke.color;
    if (!stroke.strokeEnabled) {
        inkColor = 0x99595959u;
        ink.color = inkColor;
        ink.width = 1.5f;
        ink.pressureAmount = 0.0f;
        ink.taperStart = false;
        ink.taperEnd = false;
    }

    cosmos::buildStrokeMesh(ink, scratch_);
    if (scratch_.size() < 4) {
        return;
    }

    const size_t bytes = scratch_.size() * sizeof(cosmos::InkVertex);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(bytes),
                 scratch_.data(), GL_STREAM_DRAW);
    inkCapacity_ = bytes;

    const GLsizei stride = static_cast<GLsizei>(sizeof(cosmos::InkVertex));
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, stride,
                          reinterpret_cast<const void*>(0));
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, stride,
                          reinterpret_cast<const void*>(sizeof(float) * 2));

    const float ia = static_cast<float>((inkColor >> 24) & 0xFFu) / 255.0f;
    const float ir = static_cast<float>((inkColor >> 16) & 0xFFu) / 255.0f;
    const float ig = static_cast<float>((inkColor >> 8) & 0xFFu) / 255.0f;
    const float ib = static_cast<float>(inkColor & 0xFFu) / 255.0f;
    glUniform4f(iuColor_, ir, ig, ib, ia * stroke.opacity);

    glDrawArrays(GL_TRIANGLE_STRIP, 0, static_cast<GLsizei>(scratch_.size()));
}
