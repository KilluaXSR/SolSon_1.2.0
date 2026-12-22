package com.solson.experience.fiber.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Dual-weight geometric optical icon family for Fiber.
 * All directional glyphs explicitly set autoMirrored = true for Arabic RTL.
 */
object FiberOpticIcons {

    private fun icon(
        name: String,
        autoMirrored: Boolean = false,
        block: ImageVector.Builder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirrored
    ).apply(block).build()

    private fun ImageVector.Builder.strokePath(
        strokeWidth: Float = 1.6f,
        pathBuilder: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit
    ) {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Square,
            strokeLineJoin = StrokeJoin.Miter,
            pathBuilder = pathBuilder
        )
    }

    private fun ImageVector.Builder.roundStrokePath(
        strokeWidth: Float = 1.6f,
        pathBuilder: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit
    ) {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = pathBuilder
        )
    }

    private fun ImageVector.Builder.fillPath(
        pathBuilder: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit
    ) {
        path(
            fill = SolidColor(Color.Black),
            pathBuilder = pathBuilder
        )
    }

    val Menu: ImageVector by lazy {
        icon("FiberMenu") {
            strokePath(1.7f) {
                moveTo(4f, 8f); lineTo(20f, 8f)
            }
            strokePath(1.25f) {
                moveTo(4f, 12.5f); lineTo(14f, 12.5f)
            }
            strokePath(1.7f) {
                moveTo(4f, 17f); lineTo(18f, 17f)
            }
        }
    }

    val Back: ImageVector by lazy {
        icon("FiberBack", autoMirrored = true) {
            strokePath(1.7f) {
                moveTo(14.5f, 5.5f); lineTo(8f, 12f); lineTo(14.5f, 18.5f)
            }
            strokePath(1.2f) {
                moveTo(8.5f, 12f); lineTo(19f, 12f)
            }
        }
    }

    val Close: ImageVector by lazy {
        icon("FiberClose") {
            strokePath(1.6f) {
                moveTo(6.5f, 6.5f); lineTo(17.5f, 17.5f)
                moveTo(17.5f, 6.5f); lineTo(6.5f, 17.5f)
            }
        }
    }

    val NewChat: ImageVector by lazy {
        icon("FiberNewChat") {
            strokePath(1.4f) {
                moveTo(12f, 4f); lineTo(5f, 4f); lineTo(5f, 19f); lineTo(19f, 19f); lineTo(19f, 12f)
            }
            strokePath(1.75f) {
                moveTo(17f, 3.5f); lineTo(17f, 10.5f)
                moveTo(13.5f, 7f); lineTo(20.5f, 7f)
            }
        }
    }

    val Send: ImageVector by lazy {
        icon("FiberSend", autoMirrored = true) {
            strokePath(1.7f) {
                moveTo(4f, 12f); lineTo(19f, 12f)
                moveTo(13f, 6f); lineTo(19.5f, 12f); lineTo(13f, 18f)
            }
            fillPath {
                moveTo(4f, 10.5f); lineTo(6.5f, 12f); lineTo(4f, 13.5f); close()
            }
        }
    }

    val Stop: ImageVector by lazy {
        icon("FiberStop") {
            fillPath {
                moveTo(8.5f, 6.5f); lineTo(15.5f, 6.5f); lineTo(17.5f, 8.5f)
                lineTo(17.5f, 15.5f); lineTo(15.5f, 17.5f); lineTo(8.5f, 17.5f)
                lineTo(6.5f, 15.5f); lineTo(6.5f, 8.5f); close()
            }
        }
    }

    val Mic: ImageVector by lazy {
        icon("FiberMic") {
            roundStrokePath(1.6f) {
                moveTo(12f, 4f); lineTo(12f, 12.5f)
            }
            strokePath(1.4f) {
                moveTo(9.5f, 6.5f); lineTo(9.5f, 10.5f)
                moveTo(14.5f, 6.5f); lineTo(14.5f, 10.5f)
            }
            roundStrokePath(1.35f) {
                moveTo(6.5f, 11.5f); curveTo(6.5f, 15f, 9f, 17f, 12f, 17f)
                curveTo(15f, 17f, 17.5f, 15f, 17.5f, 11.5f)
                moveTo(12f, 17f); lineTo(12f, 20.5f)
                moveTo(8.5f, 20.5f); lineTo(15.5f, 20.5f)
            }
        }
    }

    val SearchWeb: ImageVector by lazy {
        icon("FiberSearchWeb") {
            roundStrokePath(1.5f) {
                moveTo(12f, 4f); curveTo(7.6f, 4f, 4f, 7.6f, 4f, 12f)
                curveTo(4f, 16.4f, 7.6f, 20f, 12f, 20f)
                curveTo(16.4f, 20f, 20f, 16.4f, 20f, 12f)
                curveTo(20f, 7.6f, 16.4f, 4f, 12f, 4f); close()
            }
            strokePath(1.1f) {
                moveTo(4.4f, 12f); lineTo(19.6f, 12f)
                moveTo(12f, 4.2f); curveTo(9.4f, 7f, 9.4f, 17f, 12f, 19.8f)
                moveTo(12f, 4.2f); curveTo(14.6f, 7f, 14.6f, 17f, 12f, 19.8f)
            }
        }
    }

    val Models: ImageVector by lazy {
        icon("FiberModels") {
            strokePath(1.6f) {
                moveTo(12f, 3.5f); lineTo(19.5f, 7.8f); lineTo(19.5f, 16.2f)
                lineTo(12f, 20.5f); lineTo(4.5f, 16.2f); lineTo(4.5f, 7.8f); close()
            }
            strokePath(1.1f) {
                moveTo(4.5f, 7.8f); lineTo(12f, 12f); lineTo(19.5f, 7.8f)
                moveTo(12f, 12f); lineTo(12f, 20.5f)
            }
            fillPath {
                moveTo(12f, 10.2f); lineTo(13.8f, 12f); lineTo(12f, 13.8f); lineTo(10.2f, 12f); close()
            }
        }
    }

    val Memory: ImageVector by lazy {
        icon("FiberMemory") {
            strokePath(1.5f) {
                moveTo(7f, 7f); lineTo(17f, 7f); lineTo(17f, 17f); lineTo(7f, 17f); close()
            }
            strokePath(1.2f) {
                moveTo(9.5f, 3.5f); lineTo(9.5f, 7f)
                moveTo(14.5f, 3.5f); lineTo(14.5f, 7f)
                moveTo(9.5f, 17f); lineTo(9.5f, 20.5f)
                moveTo(14.5f, 17f); lineTo(14.5f, 20.5f)
                moveTo(3.5f, 9.5f); lineTo(7f, 9.5f)
                moveTo(3.5f, 14.5f); lineTo(7f, 14.5f)
                moveTo(17f, 9.5f); lineTo(20.5f, 9.5f)
                moveTo(17f, 14.5f); lineTo(20.5f, 14.5f)
            }
            fillPath {
                moveTo(10.5f, 10.5f); lineTo(13.5f, 10.5f); lineTo(13.5f, 13.5f); lineTo(10.5f, 13.5f); close()
            }
        }
    }

    val MediaLibrary: ImageVector by lazy {
        icon("FiberMediaLibrary") {
            strokePath(1.5f) {
                moveTo(4f, 5.5f); lineTo(20f, 5.5f); lineTo(20f, 18.5f); lineTo(4f, 18.5f); close()
            }
            strokePath(1.15f) {
                moveTo(4.5f, 15.5f); lineTo(9.5f, 10.5f); lineTo(14f, 15f)
                moveTo(12.5f, 13.5f); lineTo(15.5f, 10.5f); lineTo(19.5f, 14.5f)
            }
            fillPath {
                moveTo(15.5f, 8.2f); lineTo(17f, 8.2f); lineTo(17f, 9.7f); lineTo(15.5f, 9.7f); close()
            }
        }
    }

    val Settings: ImageVector by lazy {
        icon("FiberSettings") {
            strokePath(1.25f) {
                moveTo(4f, 7f); lineTo(20f, 7f)
                moveTo(4f, 12f); lineTo(20f, 12f)
                moveTo(4f, 17f); lineTo(20f, 17f)
            }
            fillPath {
                moveTo(7.5f, 5.2f); lineTo(10.5f, 5.2f); lineTo(10.5f, 8.8f); lineTo(7.5f, 8.8f); close()
                moveTo(14f, 10.2f); lineTo(17f, 10.2f); lineTo(17f, 13.8f); lineTo(14f, 13.8f); close()
                moveTo(8.5f, 15.2f); lineTo(11.5f, 15.2f); lineTo(11.5f, 18.8f); lineTo(8.5f, 18.8f); close()
            }
        }
    }

    val Copy: ImageVector by lazy {
        icon("FiberCopy") {
            strokePath(1.5f) {
                moveTo(8.5f, 8.5f); lineTo(19f, 8.5f); lineTo(19f, 19.5f); lineTo(8.5f, 19.5f); close()
            }
            strokePath(1.2f) {
                moveTo(15.5f, 8.5f); lineTo(15.5f, 4.5f); lineTo(5f, 4.5f); lineTo(5f, 15.5f); lineTo(8.5f, 15.5f)
            }
        }
    }

    val Regenerate: ImageVector by lazy {
        icon("FiberRegenerate") {
            roundStrokePath(1.5f) {
                moveTo(18.5f, 10f); curveTo(17.5f, 6.2f, 14.3f, 4f, 10.6f, 4.6f)
                curveTo(6.8f, 5.2f, 4.2f, 8.6f, 4.6f, 12.4f)
                curveTo(5f, 16.4f, 8.4f, 19.5f, 12.4f, 19.3f)
                curveTo(15.2f, 19.2f, 17.6f, 17.5f, 18.6f, 15f)
            }
            strokePath(1.6f) {
                moveTo(18.5f, 5.5f); lineTo(18.5f, 10.2f); lineTo(14f, 10.2f)
            }
        }
    }

    val Edit: ImageVector by lazy {
        icon("FiberEdit", autoMirrored = true) {
            strokePath(1.5f) {
                moveTo(5f, 19f); lineTo(9f, 18f); lineTo(18.5f, 8.5f); lineTo(15.5f, 5.5f); lineTo(6f, 15f); close()
            }
            strokePath(1.1f) {
                moveTo(13.5f, 7.5f); lineTo(16.5f, 10.5f)
            }
        }
    }

    val Delete: ImageVector by lazy {
        icon("FiberDelete") {
            strokePath(1.5f) {
                moveTo(4.5f, 7f); lineTo(19.5f, 7f)
                moveTo(9f, 7f); lineTo(9f, 4.5f); lineTo(15f, 4.5f); lineTo(15f, 7f)
                moveTo(6.5f, 7f); lineTo(7.5f, 19.5f); lineTo(16.5f, 19.5f); lineTo(17.5f, 7f)
            }
            strokePath(1.1f) {
                moveTo(10.5f, 10.5f); lineTo(10.5f, 16.5f)
                moveTo(13.5f, 10.5f); lineTo(13.5f, 16.5f)
            }
        }
    }

    val Download: ImageVector by lazy {
        icon("FiberDownload") {
            strokePath(1.65f) {
                moveTo(12f, 4f); lineTo(12f, 14.5f)
                moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f)
            }
            strokePath(1.35f) {
                moveTo(5f, 19f); lineTo(19f, 19f)
            }
        }
    }

    val ThumbUp: ImageVector by lazy {
        icon("FiberThumbUp") {
            roundStrokePath(1.45f) {
                moveTo(7f, 11f); lineTo(7f, 19f); lineTo(4f, 19f); lineTo(4f, 11f); close()
                moveTo(7f, 11.5f); lineTo(11f, 5f); lineTo(12.5f, 5.5f); lineTo(12f, 10f)
                lineTo(18.5f, 10f); lineTo(19.5f, 12f); lineTo(17.5f, 19f); lineTo(7f, 19f)
            }
        }
    }

    val ThumbDown: ImageVector by lazy {
        icon("FiberThumbDown") {
            roundStrokePath(1.45f) {
                moveTo(7f, 13f); lineTo(7f, 5f); lineTo(4f, 5f); lineTo(4f, 13f); close()
                moveTo(7f, 12.5f); lineTo(11f, 19f); lineTo(12.5f, 18.5f); lineTo(12f, 14f)
                lineTo(18.5f, 14f); lineTo(19.5f, 12f); lineTo(17.5f, 5f); lineTo(7f, 5f)
            }
        }
    }

    val LaunchDiagonal: ImageVector by lazy {
        icon("FiberLaunchDiagonal", autoMirrored = true) {
            strokePath(1.5f) {
                moveTo(7f, 17f); lineTo(17f, 7f)
                moveTo(9.5f, 7f); lineTo(17f, 7f); lineTo(17f, 14.5f)
            }
        }
    }

    val CaliperChevron: ImageVector by lazy {
        icon("FiberCaliperChevron") {
            strokePath(1.55f) {
                moveTo(7f, 9.5f); lineTo(12f, 14.5f); lineTo(17f, 9.5f)
            }
        }
    }

    val WarningShard: ImageVector by lazy {
        icon("FiberWarningShard") {
            strokePath(1.5f) {
                moveTo(12f, 4f); lineTo(20f, 18.5f); lineTo(4f, 18.5f); close()
            }
            strokePath(1.6f) {
                moveTo(12f, 9.5f); lineTo(12f, 13.8f)
            }
            fillPath {
                moveTo(11.1f, 15.6f); lineTo(12.9f, 15.6f); lineTo(12.9f, 17.2f); lineTo(11.1f, 17.2f); close()
            }
        }
    }

    val VerifiedSeal: ImageVector by lazy {
        icon("FiberVerifiedSeal") {
            strokePath(1.45f) {
                moveTo(12f, 3.5f); lineTo(18.5f, 6.2f); lineTo(18.5f, 12.2f)
                curveTo(18.5f, 16.2f, 15.7f, 19f, 12f, 20.5f)
                curveTo(8.3f, 19f, 5.5f, 16.2f, 5.5f, 12.2f); lineTo(5.5f, 6.2f); close()
            }
            strokePath(1.65f) {
                moveTo(8.8f, 12.2f); lineTo(11.1f, 14.5f); lineTo(15.5f, 9.8f)
            }
        }
    }

    val SearchHistory: ImageVector by lazy {
        icon("FiberSearchHistory") {
            roundStrokePath(1.5f) {
                moveTo(10.5f, 4.5f); curveTo(7.2f, 4.5f, 4.5f, 7.2f, 4.5f, 10.5f)
                curveTo(4.5f, 13.8f, 7.2f, 16.5f, 10.5f, 16.5f)
                curveTo(13.8f, 16.5f, 16.5f, 13.8f, 16.5f, 10.5f)
                curveTo(16.5f, 7.2f, 13.8f, 4.5f, 10.5f, 4.5f); close()
                moveTo(15f, 15f); lineTo(19.5f, 19.5f)
            }
        }
    }

    val MoreDots: ImageVector by lazy {
        icon("FiberMoreDots") {
            fillPath {
                moveTo(5.5f, 10.8f); lineTo(7.9f, 10.8f); lineTo(7.9f, 13.2f); lineTo(5.5f, 13.2f); close()
                moveTo(10.8f, 10.8f); lineTo(13.2f, 10.8f); lineTo(13.2f, 13.2f); lineTo(10.8f, 13.2f); close()
                moveTo(16.1f, 10.8f); lineTo(18.5f, 10.8f); lineTo(18.5f, 13.2f); lineTo(16.1f, 13.2f); close()
            }
        }
    }

    val ArrowDown: ImageVector by lazy {
        icon("FiberArrowDown") {
            strokePath(1.6f) {
                moveTo(12f, 5f); lineTo(12f, 18f)
                moveTo(7f, 13.5f); lineTo(12f, 18.5f); lineTo(17f, 13.5f)
            }
        }
    }

    val Check: ImageVector by lazy {
        icon("FiberCheck") {
            strokePath(1.8f) {
                moveTo(5f, 12.5f); lineTo(9.8f, 17.2f); lineTo(19.2f, 7.5f)
            }
        }
    }

    val Speaker: ImageVector by lazy {
        icon("FiberSpeaker", autoMirrored = true) {
            strokePath(1.5f) {
                moveTo(4.5f, 9.5f); lineTo(8.5f, 9.5f); lineTo(13.5f, 5.5f)
                lineTo(13.5f, 18.5f); lineTo(8.5f, 14.5f); lineTo(4.5f, 14.5f); close()
            }
            roundStrokePath(1.35f) {
                moveTo(16.5f, 9f); curveTo(18f, 10.6f, 18f, 13.4f, 16.5f, 15f)
                moveTo(19f, 6.8f); curveTo(21.4f, 9.6f, 21.4f, 14.4f, 19f, 17.2f)
            }
        }
    }

    val SparkPrism: ImageVector by lazy {
        icon("FiberSparkPrism") {
            strokePath(1.45f) {
                moveTo(12f, 3.5f); lineTo(14.6f, 9.4f); lineTo(20.5f, 12f)
                lineTo(14.6f, 14.6f); lineTo(12f, 20.5f); lineTo(9.4f, 14.6f)
                lineTo(3.5f, 12f); lineTo(9.4f, 9.4f); close()
            }
            fillPath {
                moveTo(12f, 10.5f); lineTo(13.5f, 12f); lineTo(12f, 13.5f); lineTo(10.5f, 12f); close()
            }
        }
    }
}
