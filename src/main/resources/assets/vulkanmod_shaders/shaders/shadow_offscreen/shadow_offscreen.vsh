#version 450

// Real light-space transform (ShadowLight, built from the actual current sun direction) supplied
// as a push constant - the simplest option for a single 64-byte value that changes every frame
// and has no other consumer yet.
layout(push_constant) uniform PushConstants {
    mat4 lightViewProjection;
};

// Real per-vertex world-relative position from an actual compiled terrain section
// (TerrainPositionSample/TerrainShadowMesh), replacing the earlier fixed test-triangle array now
// that capturing and uploading real geometry is proven.
layout(location = 0) in vec3 position;

void main() {
    gl_Position = lightViewProjection * vec4(position, 1.0);
}
