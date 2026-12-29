#version 450

// A small quad confined to the top-right corner (NDC [0.6,0.95] x [0.6,0.95]) - no vertex
// buffer, same gl_VertexIndex-driven trick as the other test pipelines, but deliberately NOT
// full-screen so it doesn't visually overlap or get confused with the existing MRT stripes and
// Phase 2 triangle, which are still drawn every frame too.
void main() {
    vec2 positions[6] = vec2[](
        vec2(0.6, 0.6), vec2(0.95, 0.6), vec2(0.6, 0.95),
        vec2(0.6, 0.95), vec2(0.95, 0.6), vec2(0.95, 0.95)
    );
    gl_Position = vec4(positions[gl_VertexIndex], 0.0, 1.0);
}
