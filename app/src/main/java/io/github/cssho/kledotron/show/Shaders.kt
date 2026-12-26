package io.github.cssho.kledotron.show

/** 線 1 本を、太さと光のにじみの分だけ広げた四角として描く。 */
const val LINE_VERTEX = """#version 300 es
layout(location = 0) in vec2 corner;
layout(location = 1) in vec4 ends;
layout(location = 2) in vec4 shape;
layout(location = 3) in vec4 tint;
uniform vec2 scale;
uniform float pixel;
out vec2 local;
flat out vec4 size;
flat out vec2 strength;
flat out vec4 color;
void main() {
    vec2 along = ends.zw - ends.xy;
    float len = length(along);
    vec2 direction = len > 1e-6 ? along / len : vec2(1.0, 0.0);
    float width = max(shape.x, pixel * 0.6);
    float reach = width * (3.0 + shape.w * 2.0) + pixel * 2.0;
    local = vec2(corner.x * (len * 0.5 + reach), corner.y * reach);
    vec2 place = (ends.xy + ends.zw) * 0.5 + direction * local.x + vec2(-direction.y, direction.x) * local.y;
    size = vec4(len * 0.5, width, reach, shape.w);
    strength = shape.yz;
    color = tint;
    gl_Position = vec4(place * scale, 0.0, 1.0);
}
"""

const val LINE_FRAGMENT = """#version 300 es
precision highp float;
in vec2 local;
flat in vec4 size;
flat in vec2 strength;
flat in vec4 color;
uniform float pixel;
out vec4 result;
void main() {
    float away = length(vec2(max(abs(local.x) - size.x, 0.0), local.y));
    // にじむ線は、中心から外へなだらかに消える。
    float blurred = size.y * size.w;
    float core = (1.0 - smoothstep(size.y - pixel - blurred, size.y + pixel + blurred * 3.0, away)) * (1.0 - 0.3 * size.w);
    float halo = max(1.0 - away / size.z, 0.0);
    float at = clamp(local.x / max(size.x * 2.0, 1e-6) + 0.5, 0.0, 1.0);
    float light = (core + halo * halo * 0.35) * mix(strength.x, strength.y, at);
    // 不透明度の所に、残像の濃さを入れる。
    result = vec4(color.rgb * light, color.a * min(light * 4.0, 1.0));
}
"""

/** 画面いっぱいの三角形。頂点のデータはいらない。 */
const val FULL_VERTEX = """#version 300 es
out vec2 uv;
void main() {
    uv = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
}
"""

/** 前の残像を少し広げ、渦のように回しながら弱め、今の絵と明るい方を残す。 */
const val TRAIL_FRAGMENT = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D before;
uniform sampler2D now;
uniform float decay;
uniform float spread;
uniform vec2 swirl;
out vec4 result;
void main() {
    vec2 at = (uv - 0.5) * vec2(0.5625, 1.0) * spread;
    vec2 from = vec2(at.x * swirl.x - at.y * swirl.y, at.x * swirl.y + at.y * swirl.x) / vec2(0.5625, 1.0) + 0.5;
    vec3 old = max(texture(before, from).rgb * decay - 0.0025, 0.0);
    vec4 fresh = texture(now, uv);
    result = vec4(max(old, fresh.rgb * fresh.a), 1.0);
}
"""

/** 画像を置く場所。`low` は左下、`high` は右上で、画面の端が ±1。 */
const val CAPTION_VERTEX = """#version 300 es
uniform vec2 low;
uniform vec2 high;
out vec2 uv;
void main() {
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    uv = vec2(corner.x, 1.0 - corner.y);
    gl_Position = vec4(mix(low, high, corner), 0.0, 1.0);
}
"""

const val CAPTION_FRAGMENT = """#version 300 es
precision mediump float;
in vec2 uv;
uniform sampler2D image;
out vec4 result;
void main() {
    result = texture(image, uv);
}
"""

/** 縦か横に 9 点でぼかす。 */
const val BLUR_FRAGMENT = """#version 300 es
precision mediump float;
in vec2 uv;
uniform sampler2D image;
uniform vec2 offset;
out vec4 result;
void main() {
    vec3 sum = texture(image, uv).rgb * 0.2270270;
    sum += (texture(image, uv + offset * 1.3846154).rgb + texture(image, uv - offset * 1.3846154).rgb) * 0.3162162;
    sum += (texture(image, uv + offset * 3.2307692).rgb + texture(image, uv - offset * 3.2307692).rgb) * 0.0702703;
    result = vec4(sum, 1.0);
}
"""

/** 奥のほのかな光に、線、残像、にじみを重ね、明るすぎる所をなめらかに白へ飛ばす。 */
const val COMPOSE_FRAGMENT = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D lines;
uniform sampler2D trail;
uniform sampler2D near;
uniform sampler2D far;
uniform float seed;
uniform vec3 glow;
out vec4 result;
void main() {
    vec3 color = texture(lines, uv).rgb + texture(trail, uv).rgb * 0.4
        + texture(near, uv).rgb * 0.8 + texture(far, uv).rgb * 1.4;
    vec2 at = (uv - vec2(0.5, 0.52)) * vec2(1.125, 2.0);
    color += glow * exp(-dot(at, at) * 2.6);
    float peak = max(color.r, max(color.g, color.b));
    color += max(peak - 1.0, 0.0) * 0.35;
    color = 1.0 - exp(-color * 1.5);
    // 暗い所のなだらかな光に、縞が出ないようにする。黒は黒のまま残す。
    float noise = fract(sin(dot(gl_FragCoord.xy + seed, vec2(12.9898, 78.233))) * 43758.5453) - 0.5;
    color += noise * step(0.004, peak) / 255.0;
    result = vec4(color, 1.0);
}
"""
