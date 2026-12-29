#version 450

// Phase 4 proof: VmsStandardUniforms is a ManualUBO this mod writes real per-frame data into
// from Java (StandardUniforms.writeCurrent()) - not one of VulkanMod's own auto-populated
// uniforms. Every field is a full vec4/ivec4 (16 bytes) even where only one component is real
// data - deliberately wasteful, but it makes std140 packing trivially correct (no manual
// alignment arithmetic for mixed int/float/vec3 fields) while this is still a proof, not
// optimized for size.
layout(binding = 0) uniform VmsStandardUniforms {
    ivec4 vmsFrameCounter;
    ivec4 vmsIsEyeInWater;
    ivec4 vmsMoonPhase;
    ivec4 vmsWorldTime;
    vec4 vmsFrameTimeCounter;
    vec4 vmsNear;
    vec4 vmsFar;
    vec4 vmsRainStrength;
    vec4 vmsScreenBrightness;
    vec4 vmsTimeAngle;
    vec4 vmsViewSize;
    vec4 vmsCameraPos;
    // Sourced from the exact formula vanilla's own GameRenderer uses (verified by decompiling
    // it, not guessed): camera.rotation().conjugate() built into a pure-rotation matrix. No
    // translation baked in - world positions are already camera-relative via vmsCameraPos.
    mat4 vmsGbufferModelView;
    mat4 vmsGbufferModelViewInverse;
    mat4 vmsGbufferProjectionInverse;
};

layout(location = 0) out vec4 fragColor;

void main() {
    // Interactive proof for the new matrices: transform the view-space "straight ahead"
    // direction (0,0,-1) by gbufferModelViewInverse to get the real world-space direction the
    // camera is currently looking, then map its components to color using Minecraft's own axis
    // convention (+X east, +Y up, +Z south). Turning the camera should visibly change the
    // color in a way that makes sense: looking straight up should push the green channel to
    // max, straight down to near zero; east/west and north/south shift red/blue the same way.
    vec3 lookDir = normalize((vmsGbufferModelViewInverse * vec4(0.0, 0.0, -1.0, 0.0)).xyz);
    vec3 directionColor = lookDir * 0.5 + 0.5;

    // Secondary, smaller time-based cycle - preserves the already-confirmed "real per-frame
    // data keeps arriving" proof from the first slice without it dominating the new signal.
    float t = vmsFrameTimeCounter.x;
    float pulse = 0.5 + 0.5 * cos(6.28318 * t * 0.15);

    vec3 color = mix(directionColor, vec3(pulse), 0.15);
    fragColor = vec4(color, 0.9);
}
