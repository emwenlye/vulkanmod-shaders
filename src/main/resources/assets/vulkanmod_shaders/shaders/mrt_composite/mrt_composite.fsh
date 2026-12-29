#version 450

layout(binding = 0) uniform sampler2D Sampler0;
layout(binding = 1) uniform sampler2D Sampler1;
layout(binding = 2) uniform sampler2D Sampler2;
layout(binding = 3) uniform sampler2D Sampler3;
layout(binding = 4) uniform sampler2D Sampler4;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    // Five vertical stripes, one per MRT attachment (red, green, blue, yellow, cyan in order).
    // If all five are distinct, five genuinely separate attachments were written in one draw.
    vec4 color;
    if (texCoord.x < 0.2) color = texture(Sampler0, texCoord);
    else if (texCoord.x < 0.4) color = texture(Sampler1, texCoord);
    else if (texCoord.x < 0.6) color = texture(Sampler2, texCoord);
    else if (texCoord.x < 0.8) color = texture(Sampler3, texCoord);
    else color = texture(Sampler4, texCoord);
    fragColor = vec4(color.rgb, 0.6);
}
