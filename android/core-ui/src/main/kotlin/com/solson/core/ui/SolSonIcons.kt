package com.solson.core.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object SolSonIcons {
    private fun icon(
        name: String,
        autoMirrored: Boolean = false,
        block: ImageVector.Builder.() -> Unit
    ): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
            autoMirror = autoMirrored
        ).apply(block).build()

    private fun ImageVector.Builder.strokePath(pathData: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = pathData
        )
    }

    val Menu: ImageVector by lazy {
        icon("Menu") {
            strokePath {
                moveTo(4f, 6f); lineTo(20f, 6f)
                moveTo(4f, 12f); lineTo(20f, 12f)
                moveTo(4f, 18f); lineTo(15f, 18f)
            }
        }
    }

    val Back: ImageVector by lazy {
        icon("Back", autoMirrored = true) {
            strokePath {
                moveTo(15f, 18f); lineTo(9f, 12f); lineTo(15f, 6f)
            }
        }
    }

    val NewChat: ImageVector by lazy {
        icon("NewChat") {
            strokePath {
                moveTo(12f, 5f); lineTo(12f, 19f)
                moveTo(5f, 12f); lineTo(19f, 12f)
            }
        }
    }

    val Send: ImageVector by lazy {
        icon("Send", autoMirrored = true) {
            strokePath {
                moveTo(4f, 12f); lineTo(20f, 4f); lineTo(14f, 20f); lineTo(11f, 13f); close()
            }
        }
    }

    val Stop: ImageVector by lazy {
        icon("Stop") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 6f); lineTo(18f, 6f); lineTo(18f, 18f); lineTo(6f, 18f); close()
            }
        }
    }

    val Copy: ImageVector by lazy {
        icon("Copy") {
            strokePath {
                moveTo(9f, 9f); lineTo(20f, 9f); lineTo(20f, 20f); lineTo(9f, 20f); close()
                moveTo(5f, 15f); lineTo(4f, 15f); lineTo(4f, 4f); lineTo(15f, 4f); lineTo(15f, 5f)
            }
        }
    }

    val Regenerate: ImageVector by lazy {
        icon("Regenerate") {
            strokePath {
                moveTo(20f, 11f); arcTo(8f, 8f, 0f, false, false, 6.4f, 6.4f)
                moveTo(4f, 4f); lineTo(4f, 8f); lineTo(8f, 8f)
                moveTo(4f, 13f); arcTo(8f, 8f, 0f, false, false, 17.6f, 17.6f)
                moveTo(20f, 20f); lineTo(20f, 16f); lineTo(16f, 16f)
            }
        }
    }

    val ThumbUp: ImageVector by lazy {
        icon("ThumbUp") {
            strokePath {
                moveTo(7f, 11f); lineTo(11f, 3f); lineTo(14f, 4f); lineTo(13f, 10f)
                lineTo(20f, 10f); lineTo(18.5f, 20f); lineTo(7f, 20f); close()
                moveTo(4f, 11f); lineTo(4f, 20f)
            }
        }
    }

    val ThumbDown: ImageVector by lazy {
        icon("ThumbDown") {
            strokePath {
                moveTo(7f, 13f); lineTo(11f, 21f); lineTo(14f, 20f); lineTo(13f, 14f)
                lineTo(20f, 14f); lineTo(18.5f, 4f); lineTo(7f, 4f); close()
                moveTo(4f, 4f); lineTo(4f, 13f)
            }
        }
    }

    val Mic: ImageVector by lazy {
        icon("Mic") {
            strokePath {
                moveTo(12f, 3f); lineTo(12f, 13f)
                moveTo(9f, 6f); arcTo(3f, 3f, 0f, false, true, 15f, 6f); lineTo(15f, 11f)
                arcTo(3f, 3f, 0f, false, true, 9f, 11f); close()
                moveTo(6f, 11f); arcTo(6f, 6f, 0f, false, false, 18f, 11f)
                moveTo(12f, 17f); lineTo(12f, 21f)
                moveTo(9f, 21f); lineTo(15f, 21f)
            }
        }
    }

    val SearchWeb: ImageVector by lazy {
        icon("SearchWeb") {
            strokePath {
                moveTo(12f, 21f); arcTo(9f, 9f, 0f, true, false, 12f, 3f)
                arcTo(9f, 9f, 0f, true, false, 12f, 21f)
                moveTo(3f, 12f); lineTo(21f, 12f)
                moveTo(12f, 3f); quadTo(16f, 12f, 12f, 21f)
                moveTo(12f, 3f); quadTo(8f, 12f, 12f, 21f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        icon("Settings") {
            strokePath {
                moveTo(12f, 15f); arcTo(3f, 3f, 0f, true, false, 12f, 9f)
                arcTo(3f, 3f, 0f, true, false, 12f, 15f)
                moveTo(12f, 2f); lineTo(12f, 5f)
                moveTo(12f, 19f); lineTo(12f, 22f)
                moveTo(2f, 12f); lineTo(5f, 12f)
                moveTo(19f, 12f); lineTo(22f, 12f)
                moveTo(5f, 5f); lineTo(7.2f, 7.2f)
                moveTo(16.8f, 16.8f); lineTo(19f, 19f)
                moveTo(19f, 5f); lineTo(16.8f, 7.2f)
                moveTo(7.2f, 16.8f); lineTo(5f, 19f)
            }
        }
    }

    val Memory: ImageVector by lazy {
        icon("Memory") {
            strokePath {
                moveTo(6f, 4f); lineTo(18f, 4f); lineTo(18f, 20f); lineTo(6f, 20f); close()
                moveTo(9f, 9f); lineTo(15f, 9f)
                moveTo(9f, 13f); lineTo(15f, 13f)
                moveTo(9f, 17f); lineTo(13f, 17f)
            }
        }
    }

    val MediaLibrary: ImageVector by lazy {
        icon("MediaLibrary") {
            strokePath {
                moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 19f); lineTo(4f, 19f); close()
                moveTo(5f, 16f); lineTo(10f, 11f); lineTo(14f, 15f); lineTo(16.5f, 12.5f); lineTo(19f, 16f)
            }
        }
    }

    val ModelChip: ImageVector by lazy {
        icon("ModelChip") {
            strokePath {
                moveTo(7f, 7f); lineTo(17f, 7f); lineTo(17f, 17f); lineTo(7f, 17f); close()
                moveTo(10f, 3f); lineTo(10f, 7f)
                moveTo(14f, 3f); lineTo(14f, 7f)
                moveTo(10f, 17f); lineTo(10f, 21f)
                moveTo(14f, 17f); lineTo(14f, 21f)
                moveTo(3f, 10f); lineTo(7f, 10f)
                moveTo(3f, 14f); lineTo(7f, 14f)
                moveTo(17f, 10f); lineTo(21f, 10f)
                moveTo(17f, 14f); lineTo(21f, 14f)
            }
        }
    }

    val Delete: ImageVector by lazy {
        icon("Delete") {
            strokePath {
                moveTo(4f, 7f); lineTo(20f, 7f)
                moveTo(9f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 7f)
                moveTo(6f, 7f); lineTo(7f, 20f); lineTo(17f, 20f); lineTo(18f, 7f)
            }
        }
    }

    val Edit: ImageVector by lazy {
        icon("Edit", autoMirrored = true) {
            strokePath {
                moveTo(4f, 20f); lineTo(8f, 19f); lineTo(19f, 8f); lineTo(16f, 5f); lineTo(5f, 16f); close()
            }
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            strokePath {
                moveTo(12f, 4f); lineTo(12f, 15f)
                moveTo(7f, 11f); lineTo(12f, 16f); lineTo(17f, 11f)
                moveTo(5f, 20f); lineTo(19f, 20f)
            }
        }
    }

    val Speaker: ImageVector by lazy {
        icon("Speaker", autoMirrored = true) {
            strokePath {
                moveTo(4f, 9f); lineTo(8f, 9f); lineTo(13f, 5f)
                lineTo(13f, 19f); lineTo(8f, 15f); lineTo(4f, 15f); close()
                moveTo(16.5f, 9f); arcTo(4f, 4f, 0f, false, true, 16.5f, 15f)
                moveTo(19f, 6.5f); arcTo(7.5f, 7.5f, 0f, false, true, 19f, 17.5f)
            }
        }
    }

    val Sparkle: ImageVector by lazy {
        icon("Sparkle") {
            strokePath {
                moveTo(12f, 3f); lineTo(14.5f, 9.5f); lineTo(21f, 12f)
                lineTo(14.5f, 14.5f); lineTo(12f, 21f); lineTo(9.5f, 14.5f)
                lineTo(3f, 12f); lineTo(9.5f, 9.5f); close()
            }
        }
    }

    val Close: ImageVector by lazy {
        icon("Close") {
            strokePath {
                moveTo(6f, 6f); lineTo(18f, 18f)
                moveTo(18f, 6f); lineTo(6f, 18f)
            }
        }
    }
}
