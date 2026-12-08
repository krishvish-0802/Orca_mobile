#pragma once

namespace orca::viewport::shaders {

// Lit triangles (model, bed plate): two directional lights plus ambient, so
// faces stay readable from every side.
inline constexpr const char* kLitVertex = R"(#version 300 es
uniform mat4 u_mvp;
layout(location = 0) in vec3 a_position;
layout(location = 1) in vec3 a_normal;
out vec3 v_normal;
out vec3 v_world;
void main() {
    v_normal = a_normal;
    v_world = a_position;
    gl_Position = u_mvp * vec4(a_position, 1.0);
}
)";

inline constexpr const char* kLitFragment = R"(#version 300 es
precision mediump float;
uniform vec4 u_color;
uniform vec3 u_eye;
in vec3 v_normal;
in vec3 v_world;
out vec4 frag_color;
void main() {
    vec3 n = normalize(v_normal);
    // Light both faces of open meshes.
    if (dot(n, u_eye - v_world) < 0.0) n = -n;
    float key = max(dot(n, normalize(vec3(-0.4, -0.6, 0.7))), 0.0);
    float fill = max(dot(n, normalize(vec3(0.6, 0.3, 0.4))), 0.0);
    float light = 0.32 + 0.55 * key + 0.25 * fill;
    frag_color = vec4(u_color.rgb * light, u_color.a);
}
)";

// Model parts: object coordinates placed by u_model. Flat shading from screen
// derivatives, so any placement (mirrored, scaled) lights correctly without normals.
inline constexpr const char* kPartVertex = R"(#version 300 es
uniform mat4 u_view_proj;
uniform mat4 u_model;
layout(location = 0) in vec3 a_position;
out highp vec3 v_world;
void main() {
    vec4 world = u_model * vec4(a_position, 1.0);
    v_world = world.xyz;
    gl_Position = u_view_proj * world;
}
)";

// A cut plane (u_plane, zero when there is none) colors what lies above it with
// u_color_above, or hides it (u_clip_above) so the cut face shows. Printing
// (u_reveal at or above zero, the height printed so far, mm): nothing above it,
// faint layer lines below, the layer going down glowing hot, and the inside,
// seen through the open top, in shade. u_fade: how opaque the parts are.
inline constexpr const char* kPartFragment = R"(#version 300 es
precision highp float;
uniform vec4 u_color;
uniform vec4 u_plane;
uniform vec4 u_color_above;
uniform float u_clip_above;
uniform vec3 u_eye;
uniform float u_reveal;
uniform float u_fade;
in vec3 v_world;
out vec4 frag_color;
void main() {
    bool printing = u_reveal >= 0.0;
    if (printing && v_world.z > u_reveal) discard;
    bool above = dot(vec4(v_world, 1.0), u_plane) > 0.0;
    if (above && u_clip_above > 0.5) discard;
    vec3 n = normalize(cross(dFdx(v_world), dFdy(v_world)));
    if (dot(n, u_eye - v_world) < 0.0) n = -n;
    float key = max(dot(n, normalize(vec3(-0.4, -0.6, 0.7))), 0.0);
    float fill = max(dot(n, normalize(vec3(0.6, 0.3, 0.4))), 0.0);
    float light = 0.32 + 0.55 * key + 0.25 * fill;
    vec4 color = above ? u_color_above : u_color;
    vec3 rgb = color.rgb * light;
    if (printing) {
        rgb *= 0.93 + 0.07 * step(0.5, fract(v_world.z / 0.3));
        if (!gl_FrontFacing) rgb *= 0.5;
        float hot = smoothstep(u_reveal - 1.2, u_reveal, v_world.z);
        rgb = mix(rgb, vec3(1.0, 0.6, 0.22), hot * 0.85) + vec3(1.0, 0.42, 0.08) * hot * hot * 0.4;
    }
    frag_color = vec4(rgb, color.a * u_fade);
}
)";

// Unlit lines (bed grid and outline).
inline constexpr const char* kLineVertex = R"(#version 300 es
uniform mat4 u_mvp;
layout(location = 0) in vec3 a_position;
void main() {
    gl_Position = u_mvp * vec4(a_position, 1.0);
}
)";

inline constexpr const char* kLineFragment = R"(#version 300 es
precision mediump float;
uniform vec4 u_color;
out vec4 frag_color;
void main() {
    frag_color = u_color;
}
)";

// The backdrop: a full-screen triangle (no vertex data) shaded from u_top down
// to u_bottom, a little darker towards the corners.
inline constexpr const char* kSkyVertex = R"(#version 300 es
out vec2 v_uv;
void main() {
    vec2 p = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
    v_uv = (p + 1.0) * 0.5;
    gl_Position = vec4(p, 0.0, 1.0);
}
)";

inline constexpr const char* kSkyFragment = R"(#version 300 es
precision mediump float;
uniform vec3 u_top;
uniform vec3 u_bottom;
in vec2 v_uv;
out vec4 frag_color;
void main() {
    vec3 c = mix(u_bottom, u_top, smoothstep(0.0, 1.0, v_uv.y));
    float corner = length(v_uv - vec2(0.5, 0.55));
    c *= 1.0 - 0.18 * smoothstep(0.35, 0.95, corner);
    frag_color = vec4(c, 1.0);
}
)";

// The build plate's top, as a textured PEI sheet: a fine speckled grain, a
// faint 10 mm grid with every fifth line stronger, a rim just inside the edge,
// the origin marked (X red, Y green) and a soft sheen from the light. u_alpha
// below 1 draws it as tinted glass (seen from under the bed).
inline constexpr const char* kPlateVertex = R"(#version 300 es
uniform mat4 u_mvp;
layout(location = 0) in vec3 a_position;
out highp vec3 v_world;
void main() {
    v_world = a_position;
    gl_Position = u_mvp * vec4(a_position, 1.0);
}
)";

inline constexpr const char* kPlateFragment = R"(#version 300 es
precision highp float;
uniform vec3 u_base;
uniform vec3 u_line;
uniform vec3 u_eye;
uniform vec4 u_bounds;   // min x, min y, max x, max y
uniform float u_alpha;
in highp vec3 v_world;
out vec4 frag_color;
float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}
float grid(vec2 p, float pitch, float half_width, float aa) {
    vec2 g = abs(fract(p / pitch - 0.5) - 0.5) * pitch;
    return 1.0 - smoothstep(half_width, half_width + aa, min(g.x, g.y));
}
void main() {
    vec2 p = v_world.xy;
    float aa = max(fwidth(p.x), fwidth(p.y)) * 1.2;
    // Grain: fine speckle, a coarser mottle under it.
    float grain = 0.9 + 0.14 * hash(floor(p / 0.3)) + 0.06 * hash(floor(p / 1.7) + 13.0);
    vec3 c = u_base * grain;
    float minor = grid(p, 10.0, 0.06, aa) * 0.28;
    float major = grid(p, 50.0, 0.18, aa) * 0.55;
    c = mix(c, u_line, max(minor, major));
    // The rim, 2 mm inside the edge.
    vec2 inside = min(p - u_bounds.xy, u_bounds.zw - p);
    float edge = min(inside.x, inside.y);
    c = mix(c, u_line, (1.0 - smoothstep(0.25, 0.25 + aa, abs(edge - 2.0))) * 0.7);
    // The origin: short X (red) and Y (green) strokes from the front left corner.
    vec2 o = p - u_bounds.xy - vec2(6.0);
    if (o.x > 0.0 && o.x < 18.0 && abs(o.y) < 0.6) c = mix(c, vec3(0.86, 0.22, 0.2), 0.85);
    if (o.y > 0.0 && o.y < 18.0 && abs(o.x) < 0.6) c = mix(c, vec3(0.25, 0.7, 0.3), 0.85);
    // Light: a soft key and a sheen towards grazing views.
    vec3 v = normalize(u_eye - v_world);
    vec3 l = normalize(vec3(-0.4, -0.6, 0.7));
    float spec = pow(max(normalize(l + v).z, 0.0), 60.0) * 0.18;
    float sheen = pow(1.0 - abs(v.z), 4.0) * 0.12;
    c = c * (0.86 + 0.14 * l.z) + vec3(spec + sheen);
    frag_color = vec4(c, u_alpha);
}
)";

// Floor lines that fade out with distance from the bed (u_center, out to u_reach mm).
inline constexpr const char* kFadeLineVertex = R"(#version 300 es
uniform mat4 u_mvp;
layout(location = 0) in vec3 a_position;
out highp vec2 v_xy;
void main() {
    v_xy = a_position.xy;
    gl_Position = u_mvp * vec4(a_position, 1.0);
}
)";

inline constexpr const char* kFadeLineFragment = R"(#version 300 es
precision highp float;
uniform vec4 u_color;
uniform vec2 u_center;
uniform float u_reach;
in highp vec2 v_xy;
out vec4 frag_color;
void main() {
    float fade = 1.0 - smoothstep(u_reach * 0.25, u_reach, distance(v_xy, u_center));
    frag_color = vec4(u_color.rgb, u_color.a * fade);
}
)";

} // namespace orca::viewport::shaders
