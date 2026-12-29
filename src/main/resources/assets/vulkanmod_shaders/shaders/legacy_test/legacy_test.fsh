#version 120

varying vec3 testColor;

void main() {
    gl_FragData[0] = vec4(testColor, 0.7);
}
