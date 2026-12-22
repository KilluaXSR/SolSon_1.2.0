package com.solson.experience.fiber.signature

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * Bounded AGSL RuntimeShader wrapper for API 33+ FULL render tier.
 *
 * Verified against Android SDK: android.graphics.RuntimeShader exposes no
 * dispose(), close(), or recycle() method. Release resources deterministically
 * by clearing [paint.shader = null] and dropping references.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class SignatureAgslRenderer {

    private var shader: RuntimeShader? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun prepare(width: Float, height: Float, timeSeconds: Float, isDark: Boolean): Paint? {
        val current = try {
            shader ?: RuntimeShader(AGSL_SOURCE).also { shader = it }
        } catch (_: Throwable) {
            return null
        }

        return try {
            current.setFloatUniform("uSize", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
            current.setFloatUniform("uTime", timeSeconds)
            current.setFloatUniform("uDark", if (isDark) 1f else 0f)
            paint.shader = current
            paint
        } catch (_: Throwable) {
            release()
            null
        }
    }

    fun release() {
        paint.shader = null
        shader = null
    }

    private companion object {
        const val AGSL_SOURCE = """
            uniform float2 uSize;
            uniform float uTime;
            uniform float uDark;

            float safePow(float x, float p) {
                return pow(max(x, 0.0), p);
            }

            half4 main(float2 fragCoord) {
                float2 uv = (fragCoord / max(uSize, float2(1.0))) * 2.0 - 1.0;
                float r2 = dot(uv, uv);
                if (r2 >= 0.995) {
                    return half4(0.0);
                }

                float r = sqrt(max(r2, 0.0));
                float edgeAlpha = smoothstep(0.995, 0.955, r);
                float nz0 = sqrt(max(0.0, 1.0 - r2));

                float bottomFade = mix(
                    smoothstep(0.98, 0.34, uv.y),
                    smoothstep(0.96, 0.16, uv.y),
                    uDark
                );
                float alpha = clamp(edgeAlpha * bottomFade, 0.0, 1.0);
                if (alpha <= 0.004) {
                    return half4(0.0);
                }

                float theta = acos(clamp(nz0, -1.0, 1.0));
                float phi = atan(uv.y, uv.x);
                float swirl = phi + 1.55 * (1.0 - theta / 3.14159265) + 0.68 * uv.x - 0.52 * uv.y + uTime * 0.448;
                float ribPhase = swirl * 8.0 + uv.y * 2.2;
                float ribWave = sin(ribPhase);
                float ribCrest = cos(ribPhase);
                float flute = 0.5 + 0.5 * ribWave;

                float2 tang = float2(-sin(phi), cos(phi));
                float3 n = normalize(float3(
                    uv.x + tang.x * 0.34 * ribCrest,
                    uv.y + tang.y * 0.34 * ribCrest,
                    nz0 + 0.08 * ribWave
                ));

                float3 l1 = normalize(float3(-0.52, -0.60, 0.61));
                float3 l2 = normalize(float3(0.62, -0.18, 0.76));
                float ndl1 = max(0.0, dot(n, l1));
                float ndl2 = max(0.0, dot(n, l2));

                float3 h1 = normalize(l1 + float3(0.0, 0.0, 1.0));
                float3 h2 = normalize(l2 + float3(0.0, 0.0, 1.0));
                float ndh1 = max(0.0, dot(n, h1));
                float ndh2 = max(0.0, dot(n, h2));

                float specPrimary = safePow(ndh1, 36.0);
                float specBroad = safePow(ndh1, 7.0) * 0.36;
                float specRim = safePow(ndh2, 18.0) * 0.52;
                float fresnel = safePow(clamp(1.0 - nz0, 0.0, 1.0), 2.4);

                float baseLum = mix(0.78, 0.14, uDark);
                float metalGain = mix(0.66, 0.88, uDark);
                float dispGain = mix(0.30, 0.42, uDark);

                float grooveOcc = 0.42 + 0.58 * flute;
                float metallic = baseLum * grooveOcc +
                    metalGain * (0.20 * ndl1 + 0.14 * ndl2 + specBroad + specPrimary * 1.15 + specRim) *
                    (0.55 + 0.45 * flute);

                float film = (1.85 * (1.0 - n.z) + 0.65 * ribWave + 0.45 * (uv.x - uv.y)) * 3.14159265;
                float3 spectral = float3(
                    0.52 + 0.48 * cos(film + 0.25),
                    0.56 + 0.44 * cos(film + 1.55),
                    0.68 + 0.32 * cos(film + 2.95)
                );

                float dispMask = (0.30 + 0.70 * fresnel) * (0.25 + 0.75 * max(0.0, ribWave * 0.5 + 0.5));
                float dispWeight = clamp(dispGain * dispMask * (0.5 + 0.5 * specBroad + 0.4 * specRim), 0.0, 0.58);

                float3 color = mix(
                    float3(metallic),
                    float3(metallic * 0.55, metallic * 0.58, metallic * 0.62) + spectral * float3(0.45, 0.42, 0.46),
                    dispWeight
                ) + float3(0.16, 0.18, 0.22) * fresnel;

                color = clamp(color, 0.0, 1.0);
                return half4(color * alpha, alpha);
            }
        """
    }
}
