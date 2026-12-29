#version 450

// Three triangles at three different fixed depths, specified directly in clip space - there's
// no real scene geometry feeding this yet, and no real light-space transform either (nothing to
// transform from). This slice only proves the depth-only render target itself: that a triangle
// at a known depth actually lands in the shadow map at that depth, readable back correctly.
// Each triangle occupies a different horizontal third of the map so the three depths are
// visually distinguishable as separate bands once sampled back as grayscale.
void main() {
    vec2 positions[9] = vec2[](
        vec2(-1.0, -1.0), vec2(-0.33, -1.0), vec2(-1.0, 1.0),
        vec2(-0.33, -1.0), vec2(0.33, -1.0), vec2(-0.33, 1.0),
        vec2(0.33, -1.0), vec2(1.0, -1.0), vec2(0.33, 1.0)
    );
    float depths[9] = float[](
        0.2, 0.2, 0.2,
        0.5, 0.5, 0.5,
        0.8, 0.8, 0.8
    );
    gl_Position = vec4(positions[gl_VertexIndex], depths[gl_VertexIndex], 1.0);
}
