#version 450

// A small quad in the bottom-right corner - the bottom-left is already used by
// StandardUniformsPipeline's test square, top-right by CornerIndicatorPipeline.
layout(location = 0) out vec2 texCoord;

void main() {
    vec2 positions[6] = vec2[](
        vec2(0.6, -0.95), vec2(0.95, -0.95), vec2(0.6, -0.6),
        vec2(0.6, -0.6), vec2(0.95, -0.95), vec2(0.95, -0.6)
    );
    vec2 uvs[6] = vec2[](
        vec2(0.0, 1.0), vec2(1.0, 1.0), vec2(0.0, 0.0),
        vec2(0.0, 0.0), vec2(1.0, 1.0), vec2(1.0, 0.0)
    );
    texCoord = uvs[gl_VertexIndex];
    gl_Position = vec4(positions[gl_VertexIndex], 0.0, 1.0);
}
