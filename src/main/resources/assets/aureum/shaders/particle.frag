#version 430 compatibility

in vec2 vTexCoord;
in vec2 vLightCoord;
in vec4 vColor;
in vec3 vRelPos;
in float vFogFactor;

uniform sampler2D uAtlas;
uniform sampler2D uLightmap;
uniform vec4 uFogColor;
uniform int uSkyFogEnabled;
uniform vec3 uSkyColor;
uniform vec4 uSunriseColor;
uniform vec3 uSunDir;

out vec4 fragColor;

void main() {
    vec4 tex = texture(uAtlas, vTexCoord);
    vec4 color = vec4(tex.rgb * vColor.rgb, tex.a * vColor.a);
    if (color.a < 0.00392) {
        discard;
    }
    vec3 light = texture(uLightmap, vLightCoord).rgb;
    color.rgb *= light;
    vec3 fogCol = uFogColor.rgb;
    if (uSkyFogEnabled != 0 && vFogFactor < 0.999) {
        float lenSq = dot(vRelPos, vRelPos);
        if (lenSq > 1e-6) {
            vec3 dir = vRelPos * inversesqrt(lenSq);
            float horizonMix = smoothstep(0.0, 0.35, max(0.0, dir.y));
            fogCol = mix(fogCol, uSkyColor, horizonMix);
            if (uSunriseColor.a > 0.001) {
                float sunDot = max(0.0, dot(dir, uSunDir));
                float horizonBand = 1.0 - smoothstep(0.0, 0.45, abs(dir.y));
                float sunriseFactor = sunDot * sunDot * sunDot * horizonBand * uSunriseColor.a;
                fogCol = mix(fogCol, uSunriseColor.rgb, clamp(sunriseFactor, 0.0, 1.0));
            }
        }
    }
    color.rgb = mix(fogCol, color.rgb, vFogFactor);
    fragColor = color;
}
