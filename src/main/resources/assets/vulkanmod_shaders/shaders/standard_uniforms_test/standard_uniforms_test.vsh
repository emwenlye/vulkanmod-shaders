#version 450

// A small quad in the bottom-left corner - deliberately not full-screen and not overlapping any
// of the other test pipelines' screen regions (MRT stripes, Phase 2 triangle, Phase 3 corner
// indicator), since this is a separate proof running in the same frame.
void main() {
    vec2 positions[6] = vec2[](
        vec2(-0.95, -0.95), vec2(-0.6, -0.95), vec2(-0.95, -0.6),
        vec2(-0.95, -0.6), vec2(-0.6, -0.95), vec2(-0.6, -0.6)
    );
    gl_Position = vec4(positions[gl_VertexIndex], 0.0, 1.0);
}
