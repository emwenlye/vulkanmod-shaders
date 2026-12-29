#version 450

// Real light-space transform (ShadowLight, built from the actual current sun direction) supplied
// as a push constant - the simplest option for a single 64-byte value that changes every frame
// and has no other consumer yet.
layout(push_constant) uniform PushConstants {
    mat4 lightViewProjection;
};

// Three triangles at three different world-space heights - still not real scene geometry
// (nothing feeds that in yet), but now genuinely transformed by the real light matrix instead of
// being specified directly in clip space. Spread across x/z so they land at different positions
// in the shadow map too, not just different depths.
void main() {
    vec3 worldPositions[9] = vec3[](
        vec3(-8.0, 0.0, -8.0), vec3(8.0, 0.0, -8.0), vec3(-8.0, 0.0, 8.0),
        vec3(-8.0, 5.0, 8.0), vec3(8.0, 5.0, 8.0), vec3(8.0, 5.0, -8.0),
        vec3(0.0, 10.0, -8.0), vec3(8.0, 10.0, 8.0), vec3(-8.0, 10.0, 8.0)
    );
    gl_Position = lightViewProjection * vec4(worldPositions[gl_VertexIndex], 1.0);
}
