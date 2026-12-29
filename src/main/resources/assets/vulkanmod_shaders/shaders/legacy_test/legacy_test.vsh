#version 120

// Phase 2 in-game proof: original, written-for-this-test legacy GLSL (not BSL's - no
// copyright concern), run through LegacyGlslTranslator at runtime before compilation.
varying vec3 testColor;

void main() {
    vec2 positions[3] = vec2[](vec2(-1.0, -1.0), vec2(1.0, -1.0), vec2(-1.0, 1.0));
    gl_Position = vec4(positions[gl_VertexIndex], 0.0, 1.0);
    testColor = vec3(1.0, 0.5, 0.0);
}
