#version 330

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
#moj_import <minecraft:fog.glsl>
#endif

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
in float sphericalVertexDistance;
in float cylindricalVertexDistance;
#endif

in vec4 vertexColor;
in vec2 texCoord0;

out vec4 fragColor;

#ifdef IS_GUI
vec4 boxFilter(vec2 texel, vec2 footprint) {
    ivec2 limit = textureSize(Sampler0, 0) - 1;
    vec2 low = texel - footprint * 0.5;
    vec2 high = texel + footprint * 0.5;
    ivec2 first = ivec2(floor(low));
    ivec2 last = min(ivec2(ceil(high)) - 1, first + 15);
    vec4 sum = vec4(0.0);
    float total = 0.0;
    for (int y = first.y; y <= last.y; y++) {
        float weightY = min(high.y, float(y + 1)) - max(low.y, float(y));
        for (int x = first.x; x <= last.x; x++) {
            float weight = weightY * (min(high.x, float(x + 1)) - max(low.x, float(x)));
            vec4 sampled = texelFetch(Sampler0, clamp(ivec2(x, y), ivec2(0), limit), 0);
#ifdef IS_GRAYSCALE
            sum += sampled.rrrr * weight;
#else
            sum += vec4(sampled.rgb * sampled.a, sampled.a) * weight;
#endif
            total += weight;
        }
    }
#ifdef IS_GRAYSCALE
    return sum / total;
#else
    return sum.a > 0.0 ? vec4(sum.rgb / sum.a, sum.a / total) : vec4(0.0);
#endif
}
#endif

void main() {
#ifdef IS_GRAYSCALE
    vec4 texColor = texture(Sampler0, texCoord0).rrrr;
#else
    vec4 texColor = texture(Sampler0, texCoord0);
#endif

#ifdef IS_GUI
    vec2 texel = texCoord0 * vec2(textureSize(Sampler0, 0));
    vec2 footprint = fwidth(texel);
    if (max(footprint.x, footprint.y) > 1.001) {
        texColor = boxFilter(texel, footprint);
    }
#endif

#ifdef IS_SEE_THROUGH
    vec4 color = texColor * vertexColor;
#else
    vec4 color = texColor * vertexColor * ColorModulator;
#endif
    if (color.a < 0.1) {
        discard;
    }

#ifdef IS_SEE_THROUGH
    fragColor = color * ColorModulator;
#elif defined(IS_GUI)
    fragColor = color;
#else
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
#endif
}
