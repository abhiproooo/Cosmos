#include "renderer.h"

#include <android/log.h>

#define LOG_TAG "Cosmos"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr char kVertexShader[] = R"GLSL(#version 300 es
layout(location = 0) in vec2 aPos;

uniform vec2  uPaperSize;
uniform float uScale;
uniform vec2  uOffset;
uniform vec2  uScreen;

out vec2 vUV;

void main() {
    vec2 paper  = aPos * uPaperSize;
    vec2 screen = paper * uScale + uOffset;
    vec2 clip   = vec2(screen.x / uScreen.x * 2.0 - 1.0,
                       1.0 - screen.y / uScreen.y * 2.0);
    gl_Position = vec4(clip, 0.0, 1.0);
    vUV = paper;
}
)GLSL";

constexpr char kFragmentShader[] = R"GLSL(#version 300 es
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
    vec2 l = smoothstep(0.5 - w, 0.5, f);
    float grid = max(l.x, l.y);

    vec3 base    = uColor.rgb;
    vec3 lineCol = vec3(0.70, 0.73, 0.80);
    vec3 col     = mix(base, lineCol, grid * 0.45);

    // Crisp paper border so the canvas bounds are visible.
    vec2 e = min(vUV, uPaperSize - vUV);
    float edge = 1.0 - smoothstep(0.0, 2.5, min(e.x, e.y));
    col = mix(col, vec3(0.42, 0.45, 0.52), edge);

    fragColor = vec4(col, uColor.a);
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

}  // namespace

bool Renderer::init() {
    if (program_ != 0) {
        return true;
    }

    GLuint vertex = compileShader(GL_VERTEX_SHADER, kVertexShader);
    GLuint fragment = compileShader(GL_FRAGMENT_SHADER, kFragmentShader);
    if (vertex == 0 || fragment == 0) {
        if (vertex != 0) glDeleteShader(vertex);
        if (fragment != 0) glDeleteShader(fragment);
        return false;
    }

    program_ = glCreateProgram();
    glAttachShader(program_, vertex);
    glAttachShader(program_, fragment);
    glLinkProgram(program_);
    glDeleteShader(vertex);
    glDeleteShader(fragment);

    GLint ok = 0;
    glGetProgramiv(program_, GL_LINK_STATUS, &ok);
    if (ok != GL_TRUE) {
        char log[1024] = {0};
        glGetProgramInfoLog(program_, sizeof(log), nullptr, log);
        LOGE("program link failed: %s", log);
        glDeleteProgram(program_);
        program_ = 0;
        return false;
    }

    uPaperSize_ = glGetUniformLocation(program_, "uPaperSize");
    uScale_ = glGetUniformLocation(program_, "uScale");
    uOffset_ = glGetUniformLocation(program_, "uOffset");
    uScreen_ = glGetUniformLocation(program_, "uScreen");
    uColor_ = glGetUniformLocation(program_, "uColor");

    // Unit quad in [0,1]^2, drawn as a triangle strip.
    static const GLfloat vertices[] = {
        0.0f, 0.0f,
        1.0f, 0.0f,
        0.0f, 1.0f,
        1.0f, 1.0f,
    };
    glGenBuffers(1, &vbo_);
    glBindBuffer(GL_ARRAY_BUFFER, vbo_);
    glBufferData(GL_ARRAY_BUFFER, sizeof(vertices), vertices, GL_STATIC_DRAW);
    glBindBuffer(GL_ARRAY_BUFFER, 0);

    LOGI("renderer ready");
    return true;
}

void Renderer::shutdown() {
    if (vbo_ != 0) {
        glDeleteBuffers(1, &vbo_);
        vbo_ = 0;
    }
    if (program_ != 0) {
        glDeleteProgram(program_);
        program_ = 0;
    }
}

void Renderer::forget() {
    program_ = 0;
    vbo_ = 0;
}

void Renderer::draw(int screenWidth, int screenHeight,
                    float paperWidth, float paperHeight,
                    float scale, float offsetX, float offsetY) {
    if (program_ == 0 || screenWidth <= 0 || screenHeight <= 0) {
        return;
    }

    glViewport(0, 0, screenWidth, screenHeight);
    glDisable(GL_BLEND);
    glDisable(GL_DEPTH_TEST);
    glClearColor(0.07f, 0.07f, 0.09f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    glUseProgram(program_);
    glUniform2f(uPaperSize_, paperWidth, paperHeight);
    glUniform1f(uScale_, scale);
    glUniform2f(uOffset_, offsetX, offsetY);
    glUniform2f(uScreen_, static_cast<float>(screenWidth), static_cast<float>(screenHeight));
    glUniform4f(uColor_, 0.985f, 0.982f, 0.972f, 1.0f);

    glBindBuffer(GL_ARRAY_BUFFER, vbo_);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, nullptr);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glDisableVertexAttribArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);

    glUseProgram(0);
}
