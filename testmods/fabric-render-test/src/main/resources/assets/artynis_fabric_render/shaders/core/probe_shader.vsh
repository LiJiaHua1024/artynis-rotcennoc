#version 150

#moj_import "probe_rel.glsl"

in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(probe_rel_pos(Position), 1.0);
}
