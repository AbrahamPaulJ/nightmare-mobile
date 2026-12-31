package com.abrah.nightmare.three

/**
 * ⭐ How an object is lit: base colour, metal and roughness in a grey room with six lamps, all of it a formula, so no picture of a room ships with the app.
 * The room was measured with test balls in the viewer the PC's pictures were made with, so an object looks the same in both.
 * ⚠ Drawn on the PC from this very text (WebGL 2 reads the same language): keep it plain GLSL ES 3.00, no line made by Kotlin.
 */
internal object ObjectShader {
    const val VERTEX = """#version 300 es
layout(location = 0) in vec3 aPlace;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
uniform mat4 uClip;
out vec3 vPlace;
out vec3 vNormal;
out vec2 vUv;
void main() {
    vPlace = aPlace;
    vNormal = aNormal;
    vUv = aUv;
    gl_Position = uClip * vec4(aPlace, 1.0);
}
"""

    /** The textures are sRGB (colour) and plain (green = rough, blue = metal), as glTF has them. The colour written is ready for the screen, its alpha 1. */
    const val FRAGMENT = """#version 300 es
precision highp float;
in vec3 vPlace;
in vec3 vNormal;
in vec2 vUv;
uniform vec3 uEye;
uniform sampler2D uColor;
uniform sampler2D uMetalRough;
uniform vec3 uColorFactor;
uniform vec2 uMetalRoughFactor;
out vec4 color;

const int LAMPS = 6;
// Each lamp: where it hangs, its own right and up, half its width and height as seen from the object.
const vec3 PLACE[6] = vec3[6](vec3(-0.3407, 0.6293, -0.6985), vec3(-0.7815, 0.5878, -0.2094), vec3(0.8570, 0.5150, 0.0150), vec3(-0.8085, 0.3584, 0.4668), vec3(0.0, 0.3090, 0.9511), vec3(0.4214, 0.2756, -0.8640));
const vec2 SIZE[6] = vec2[6](vec2(0.115, 0.11), vec2(0.125, 0.12), vec2(0.215, 0.18), vec2(0.13, 0.14), vec2(0.215, 0.20), vec2(0.14, 0.14));

vec2 edge(vec2 x) { return 1.0 / (1.0 + exp(clamp(-1.7 * x, -30.0, 30.0))); }
float edge(float x) { return 1.0 / (1.0 + exp(clamp(-1.7 * x, -30.0, 30.0))); }

// The lamps as a surface of this roughness mirrors them.
float lamps(vec3 r, float rough) {
    float soft = 0.02 + 1.22 * rough * rough, sum = 0.0;
    for (int i = 0; i < LAMPS; i++) {
        vec3 c = PLACE[i];
        float d = dot(r, c);
        if (d <= 0.0) continue;
        vec3 u = normalize(vec3(c.z, 0.0, -c.x)), v = cross(c, u);
        vec2 p = vec2(dot(r, u), dot(r, v)) / max(d, 0.001);
        vec2 lit = edge((SIZE[i] - p) / soft) - edge((-SIZE[i] - p) / soft);
        sum += lit.x * lit.y * min(d * 4.0, 1.0);
    }
    return sum;
}

// The room without its lamps: a bright floor, walls and ceiling lit in their middle.
float room(vec3 r, float rough) {
    vec3 a = abs(r), q = r / max(a.x, max(a.y, a.z)), k = 1.02 - q * q;
    float glow = clamp(k.x * k.y * k.z / max(min(k.x, min(k.y, k.z)), 0.001), 0.0, 1.0);
    float floorPart = edge((-0.10 - r.y) / (0.04 + 0.7 * rough));
    float up = pow(clamp(r.y, 0.0001, 1.0), 8.0 - 6.0 * rough);
    float ground = (0.516 + 0.1 * rough) * (1.0 - 0.6 * exp(5.0 * min(r.y, 0.0)) * (1.0 - rough));
    float walls = 0.067 + mix(0.26, 0.434, up) * mix(glow, 3.0, rough);
    return mix(walls, ground, floorPart);
}

// What a matt surface gets, the lamps in it.
float matt(vec3 n) { return 1.289 + 0.697 * n.y - 0.299 * n.y * n.y; }

// How much of the mirrored light comes back (the usual two-line fit of the table for it).
vec3 shine(vec3 f0, float rough, float facing) {
    vec4 r = rough * vec4(-1.0, -0.0275, -0.572, 0.022) + vec4(1.0, 0.0425, 1.04, -0.04);
    float a = min(r.x * r.x, exp2(-9.28 * facing)) * r.x + r.y;
    vec2 ab = vec2(-1.04, 1.04) * a + r.zw;
    return f0 * ab.x + ab.y;
}

// Khronos' neutral tone curve: colours stay as they are, only what is brighter than the screen bends.
vec3 tone(vec3 c) {
    float x = min(c.r, min(c.g, c.b));
    c -= x < 0.08 ? x - 6.25 * x * x : 0.04;
    float peak = max(c.r, max(c.g, c.b));
    if (peak < 0.76) return c;
    float d = 0.24, now = 1.0 - d * d / (peak + d - 0.76);
    c *= now / peak;
    float g = 1.0 - 1.0 / (0.15 * (peak - now) + 1.0);
    return mix(c, vec3(now), g);
}

void main() {
    vec3 base = texture(uColor, vUv).rgb * uColorFactor;
    vec4 mr = texture(uMetalRough, vUv);
    float metal = clamp(mr.b * uMetalRoughFactor.x, 0.0, 1.0), rough = clamp(mr.g * uMetalRoughFactor.y, 0.045, 1.0);
    vec3 n = normalize(vNormal), v = normalize(uEye - vPlace);
    // A bend smaller than a pixel would flicker: there the surface counts as rougher.
    vec3 dx = dFdx(n), dy = dFdy(n);
    rough = sqrt(sqrt(clamp(rough * rough * rough * rough + min(0.5 * (dot(dx, dx) + dot(dy, dy)), 0.18), 0.0, 1.0)));
    float facing = clamp(dot(n, v), 0.0, 1.0);
    vec3 r = reflect(-v, n);
    vec3 light = base * (1.0 - metal) * matt(n) + shine(mix(vec3(0.04), base, metal), rough, facing) * (room(r, rough) + 19.0 * lamps(r, rough));
    vec3 c = clamp(tone(light), 0.0, 1.0);
    color = vec4(mix(12.92 * c, 1.055 * pow(max(c, vec3(0.0031308)), vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c)), 1.0);
}
"""
}
