#version 150

#moj_import <rotcennoc_verifier:v20_inc.glsl>

uniform vec4 ColorModulator;

out vec4 fragColor;

void main() {
    fragColor = v20_inc_scale(ColorModulator);
}
