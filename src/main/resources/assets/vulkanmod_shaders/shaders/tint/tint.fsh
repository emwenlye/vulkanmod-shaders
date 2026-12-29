#version 450

layout(location = 0) out vec4 fragColor;

void main() {
    // Deliberately obvious: translucent magenta over the whole screen. If this mod's
    // pipeline is really running inside VulkanMod's frame, the title screen and world
    // should both look tinted magenta.
    fragColor = vec4(1.0, 0.0, 1.0, 0.25);
}
