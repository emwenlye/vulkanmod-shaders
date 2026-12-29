#version 450

layout(binding = 0) uniform sampler2D Sampler0;
layout(binding = 1) uniform sampler2D Sampler1;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    // Left half of the screen samples the MRT pass's first attachment (should be red),
    // right half samples the second attachment (should be green). If this looks right, two
    // genuinely distinct attachments were written in one draw call.
    vec4 color = texCoord.x < 0.5 ? texture(Sampler0, texCoord) : texture(Sampler1, texCoord);
    fragColor = vec4(color.rgb, 0.6);
}
