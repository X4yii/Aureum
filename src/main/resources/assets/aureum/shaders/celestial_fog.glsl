vec3 evalCelestialPngSky(
        vec3 dir,
        vec3 sunDir,
        float celestialAlpha,
        vec4 moonUvRect,
        sampler2D sunTex,
        sampler2D moonTex
) {
    if (!(celestialAlpha > 0.001)) {
        return vec3(0.0);
    }
    vec3 celX = vec3(0.0, 0.0, 1.0);
    vec3 celZ = vec3(-sunDir.y, sunDir.x, 0.0);
    float projX = dot(dir, celX);
    float projZ = dot(dir, celZ);
    float projY = dot(dir, sunDir);
    vec3 accum = vec3(0.0);
    if (projY > 1e-4) {
        vec2 sunUv = 0.5 + vec2(projX, projZ) * (50.0 / (30.0 * projY));
        if (sunUv.x > 0.0 && sunUv.x < 1.0 && sunUv.y > 0.0 && sunUv.y < 1.0) {
            vec4 sunSample = textureLod(sunTex, sunUv, 0.0);
            accum += sunSample.rgb * (sunSample.a * celestialAlpha);
        }
    } else if (projY < -1e-4) {
        float invMoonY = 1.0 / (-projY);
        float tx = 0.5 - (projX * invMoonY) * (50.0 / 20.0);
        float tz = 0.5 + (projZ * invMoonY) * (50.0 / 20.0);
        if (tx > 0.0 && tx < 1.0 && tz > 0.0 && tz < 1.0) {
            vec2 moonUv = mix(moonUvRect.xy, moonUvRect.zw, vec2(tx, tz));
            vec4 moonSample = textureLod(moonTex, moonUv, 0.0);
            accum += moonSample.rgb * (moonSample.a * celestialAlpha);
        }
    }
    return accum;
}
