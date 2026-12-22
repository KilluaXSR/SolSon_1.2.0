package com.solson.experience.fiber.signature

import android.graphics.Bitmap
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Software ray-shaded helical ribbed metallic sphere renderer for API 29+ and
 * cached balanced/conservative render tiers.
 *
 * Implements calm silver/titanium reflection paired with controlled thin-film
 * optical dispersion inspired by reference 06417fc0, with a soft bottom
 * hemisphere fade so the sphere emerges organically from the canvas.
 */
object SignatureBitmapRenderer {

    fun render(sizePx: Int, isDark: Boolean, phaseRadians: Float = 0f): Bitmap {
        val clamped = sizePx.coerceIn(96, 512)
        val pixels = IntArray(clamped * clamped)
        val invHalf = 2f / clamped
        val lx = -0.52f
        val ly = -0.60f
        val lz = 0.61f
        val l2x = 0.62f
        val l2y = -0.18f
        val l2z = 0.76f

        val baseLum = if (isDark) 0.14f else 0.78f
        val metalGain = if (isDark) 0.88f else 0.66f
        val dispGain = if (isDark) 0.42f else 0.30f

        for (y in 0 until clamped) {
            val ny0 = (y + 0.5f) * invHalf - 1f
            val rowOffset = y * clamped
            for (x in 0 until clamped) {
                val nx0 = (x + 0.5f) * invHalf - 1f
                val r2 = nx0 * nx0 + ny0 * ny0
                if (r2 >= 0.995f) {
                    pixels[rowOffset + x] = 0
                    continue
                }

                val r = sqrt(r2)
                val edgeAlpha = smoothstep(0.995f, 0.955f, r)
                val nz0 = sqrt(max(0f, 1f - r2))

                // Lower hemisphere editorial dissolve
                val bottomFade = if (isDark) {
                    smoothstep(0.96f, 0.16f, ny0)
                } else {
                    smoothstep(0.98f, 0.34f, ny0)
                }
                val alpha = (edgeAlpha * bottomFade).coerceIn(0f, 1f)
                if (alpha <= 0.004f) {
                    pixels[rowOffset + x] = 0
                    continue
                }

                // Helical sculptural ribs inspired by optical fluted glass / machined titanium
                val theta = acos(nz0.coerceIn(-1f, 1f))
                val phi = atan2(ny0, nx0)
                val swirl = phi + 1.55f * (1f - theta / PI.toFloat()) + 0.68f * nx0 - 0.52f * ny0 + phaseRadians
                val ribPhase = swirl * 8.0f + ny0 * 2.2f
                val ribWave = sin(ribPhase)
                val ribCrest = cos(ribPhase)
                val flute = 0.5f + 0.5f * ribWave

                // Perturb surface normal along tangent for physical fluted reflections
                val tx = -sin(phi)
                val ty = cos(phi)
                val bump = 0.34f * ribCrest
                var nx = nx0 + tx * bump
                var ny = ny0 + ty * bump
                var nz = nz0 + 0.08f * ribWave
                val invLen = 1f / max(0.0001f, sqrt(nx * nx + ny * ny + nz * nz))
                nx *= invLen
                ny *= invLen
                nz *= invLen

                // Primary + secondary key lighting
                val ndl1 = max(0f, nx * lx + ny * ly + nz * lz)
                val ndl2 = max(0f, nx * l2x + ny * l2y + nz * l2z)

                // Blinn-Phong anisotropic specular
                val hx = lx
                val hy = ly
                val hz = lz + 1f
                val invH = 1f / max(0.0001f, sqrt(hx * hx + hy * hy + hz * hz))
                val ndh1 = max(0f, nx * hx * invH + ny * hy * invH + nz * hz * invH)
                val specPrimary = ndh1.pow(36f)
                val specBroad = ndh1.pow(7f) * 0.36f

                val h2x = l2x
                val h2y = l2y
                val h2z = l2z + 1f
                val invH2 = 1f / max(0.0001f, sqrt(h2x * h2x + h2y * h2y + h2z * h2z))
                val ndh2 = max(0f, nx * h2x * invH2 + ny * h2y * invH2 + nz * h2z * invH2)
                val specRim = ndh2.pow(18f) * 0.52f

                // Fresnel edge factor
                val fresnel = (1f - nz0).coerceIn(0f, 1f).pow(2.4f)

                // Restrained calm titanium luminance
                val grooveOcclusion = 0.42f + 0.58f * flute
                val metallic = baseLum * grooveOcclusion +
                    metalGain * (0.20f * ndl1 + 0.14f * ndl2 + specBroad + specPrimary * 1.15f + specRim) *
                    (0.55f + 0.45f * flute)

                // Controlled thin-film spectral dispersion concentrated on grazing ridges
                val filmThickness = (1.85f * (1f - nz) + 0.65f * ribWave + 0.45f * (nx - ny)) * PI.toFloat()
                val dispMask = (0.30f + 0.70f * fresnel) * (0.25f + 0.75f * max(0f, ribWave * 0.5f + 0.5f))
                val specR = 0.52f + 0.48f * cos(filmThickness + 0.25f)
                val specG = 0.56f + 0.44f * cos(filmThickness + 1.55f)
                val specB = 0.68f + 0.32f * cos(filmThickness + 2.95f)

                // Blend gently toward cool titanium-pearl so sphere never turns neon rainbow
                val dispWeight = (dispGain * dispMask * (0.5f + 0.5f * specBroad + 0.4f * specRim)).coerceIn(0f, 0.58f)

                val outR = (metallic * (1f - dispWeight) + (metallic * 0.55f + 0.45f * specR) * dispWeight + 0.16f * fresnel)
                    .coerceIn(0f, 1f)
                val outG = (metallic * (1f - dispWeight) + (metallic * 0.58f + 0.42f * specG) * dispWeight + 0.18f * fresnel)
                    .coerceIn(0f, 1f)
                val outB = (metallic * (1f - dispWeight) + (metallic * 0.62f + 0.46f * specB) * dispWeight + 0.22f * fresnel)
                    .coerceIn(0f, 1f)

                val ai = (alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
                val ri = (outR * 255f + 0.5f).toInt().coerceIn(0, 255)
                val gi = (outG * 255f + 0.5f).toInt().coerceIn(0, 255)
                val bi = (outB * 255f + 0.5f).toInt().coerceIn(0, 255)
                pixels[rowOffset + x] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }

        val bitmap = Bitmap.createBitmap(clamped, clamped, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, clamped, 0, 0, clamped, clamped)
        return bitmap
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val denom = edge1 - edge0
        if (denom == 0f) return 0f
        val t = ((x - edge0) / denom).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
