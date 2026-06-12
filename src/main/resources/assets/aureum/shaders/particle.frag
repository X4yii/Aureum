#version 430 compatibility

in vec2 vTexCoord;
in vec2 vLightCoord;
in vec4 vColor;
in float vFogFactor;

uniform sampler2D uAtlas;
uniform sampler2D uLightmap;
uniform vec4 uFogColor;

out vec4 fragColor;

void main() {
    vec4 tex = texture(uAtlas, vTexCoord);
    vec4 color = vec4(tex.rgb * vColor.rgb, tex.a * vColor.a);
    if (color.a < 0.00392) {
        discard;
    }
    vec3 light = texture(uLightmap, vLightCoord).rgb;
    color.rgb *= light;
    color.rgb = mix(uFogColor.rgb, color.rgb, vFogFactor);
    fragColor = color;
}
