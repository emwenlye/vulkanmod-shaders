#version 450

// No color output at all - this render pass has zero color attachments, only depth. The
// rasterizer and depth test still need a fragment shader stage to run, even with nothing for it
// to write.
void main() {
}
