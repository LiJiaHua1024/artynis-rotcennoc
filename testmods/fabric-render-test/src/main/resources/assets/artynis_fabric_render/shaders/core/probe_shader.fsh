#version 150

#moj_import <artynis_fabric_render:probe_inc.glsl>

uniform vec4 ColorModulator;

out vec4 fragColor;

void main() {
    fragColor = probe_inc_scale(ColorModulator);
}
