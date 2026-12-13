package com.unlocker.app.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.unlocker.app.data.ProfileIcon

object UnlockerIcons {
    private val stroke = SolidColor(Color.Black)

    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = stroke,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()
    }

    private fun multiStrokeIcon(name: String, paths: List<PathBuilder.() -> Unit>): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            for (p in paths) {
                path(
                    fill = null,
                    stroke = stroke,
                    strokeLineWidth = 1.9f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                    pathBuilder = p,
                )
            }
        }.build()
    }

    val Home: ImageVector by lazy {
        multiStrokeIcon(
            "Home",
            listOf(
                {
                    moveTo(3f, 10.5f)
                    lineTo(12f, 3.5f)
                    lineTo(21f, 10.5f)
                },
                {
                    moveTo(5.5f, 9f)
                    verticalLineTo(19.5f)
                    arcTo(1.5f, 1.5f, 0f, false, false, 7f, 21f)
                    horizontalLineTo(17f)
                    arcTo(1.5f, 1.5f, 0f, false, false, 18.5f, 19.5f)
                    verticalLineTo(9f)
                },
                {
                    moveTo(9.5f, 21f)
                    verticalLineTo(14.5f)
                    horizontalLineTo(14.5f)
                    verticalLineTo(21f)
                },
            ),
        )
    }

    val Play: ImageVector by lazy {
        multiStrokeIcon(
            "Play",
            listOf(
                {
                    moveTo(4f, 6.5f)
                    arcTo(2.5f, 2.5f, 0f, false, true, 6.5f, 4f)
                    horizontalLineTo(17.5f)
                    arcTo(2.5f, 2.5f, 0f, false, true, 20f, 6.5f)
                    verticalLineTo(17.5f)
                    arcTo(2.5f, 2.5f, 0f, false, true, 17.5f, 20f)
                    horizontalLineTo(6.5f)
                    arcTo(2.5f, 2.5f, 0f, false, true, 4f, 17.5f)
                    close()
                },
                {
                    moveTo(10f, 8.5f)
                    lineTo(16f, 12f)
                    lineTo(10f, 15.5f)
                    close()
                },
            ),
        )
    }

    val Send: ImageVector by lazy {
        multiStrokeIcon(
            "Send",
            listOf(
                {
                    moveTo(21f, 3.5f)
                    lineTo(3f, 11.2f)
                    lineTo(10.2f, 13.8f)
                    lineTo(13.5f, 21f)
                    close()
                },
                {
                    moveTo(21f, 3.5f)
                    lineTo(10.2f, 13.8f)
                },
            ),
        )
    }

    val Service: ImageVector by lazy {
        multiStrokeIcon(
            "Service",
            listOf(
                {
                    moveTo(12f, 2.5f)
                    lineTo(19f, 5.2f)
                    verticalLineTo(11.3f)
                    curveTo(19f, 16.2f, 15.9f, 20.1f, 12f, 21.5f)
                    curveTo(8.1f, 20.1f, 5f, 16.2f, 5f, 11.3f)
                    verticalLineTo(5.2f)
                    close()
                },
                {
                    moveTo(9.2f, 12.2f)
                    lineTo(11.2f, 14.2f)
                    lineTo(15.2f, 9.8f)
                },
            ),
        )
    }

    val Power: ImageVector by lazy {
        multiStrokeIcon(
            "Power",
            listOf(
                {
                    moveTo(12f, 3f)
                    verticalLineTo(11.5f)
                },
                {
                    moveTo(17.6f, 6.6f)
                    arcTo(8.2f, 8.2f, 0f, true, true, 6.4f, 6.6f)
                },
            ),
        )
    }

    val Wifi: ImageVector by lazy {
        multiStrokeIcon(
            "Wifi",
            listOf(
                { moveTo(3f, 8.5f); curveTo(8.2f, 4.2f, 15.8f, 4.2f, 21f, 8.5f) },
                { moveTo(6.3f, 12.2f); curveTo(9.6f, 9.3f, 14.4f, 9.3f, 17.7f, 12.2f) },
                { moveTo(9.8f, 15.8f); curveTo(11.1f, 14.7f, 12.9f, 14.7f, 14.2f, 15.8f) },
                { moveTo(12f, 19.2f); lineTo(12.01f, 19.2f) },
            ),
        )
    }

    val Cellular: ImageVector by lazy {
        multiStrokeIcon(
            "Cellular",
            listOf(
                { moveTo(5f, 19f); verticalLineTo(15f) },
                { moveTo(9.5f, 19f); verticalLineTo(12f) },
                { moveTo(14f, 19f); verticalLineTo(8.5f) },
                { moveTo(18.5f, 19f); verticalLineTo(5f) },
            ),
        )
    }

    val Doctor: ImageVector by lazy {
        multiStrokeIcon(
            "Doctor",
            listOf(
                {
                    moveTo(3f, 12f)
                    horizontalLineTo(7f)
                    lineTo(9.5f, 6f)
                    lineTo(13.5f, 18f)
                    lineTo(16.5f, 10f)
                    lineTo(18f, 12f)
                    horizontalLineTo(21f)
                },
            ),
        )
    }

    val Refresh: ImageVector by lazy {
        multiStrokeIcon(
            "Refresh",
            listOf(
                { moveTo(20f, 11f); arcTo(8f, 8f, 0f, false, false, 5.5f, 6.5f); lineTo(4f, 8f) },
                { moveTo(4f, 4f); verticalLineTo(8f); horizontalLineTo(8f) },
                { moveTo(4f, 13f); arcTo(8f, 8f, 0f, false, false, 18.5f, 17.5f); lineTo(20f, 16f) },
                { moveTo(20f, 20f); verticalLineTo(16f); horizontalLineTo(16f) },
            ),
        )
    }

    val Check: ImageVector by lazy {
        icon("Check") {
            moveTo(5f, 12.5f)
            lineTo(9.8f, 17.2f)
            lineTo(19f, 7.5f)
        }
    }

    val Warning: ImageVector by lazy {
        multiStrokeIcon(
            "Warning",
            listOf(
                {
                    moveTo(12f, 3.8f)
                    lineTo(21f, 19.5f)
                    horizontalLineTo(3f)
                    close()
                },
                { moveTo(12f, 9.8f); verticalLineTo(13.8f) },
                { moveTo(12f, 16.8f); lineTo(12.01f, 16.8f) },
            ),
        )
    }

    val Add: ImageVector by lazy {
        multiStrokeIcon(
            "Add",
            listOf(
                { moveTo(12f, 5f); verticalLineTo(19f) },
                { moveTo(5f, 12f); horizontalLineTo(19f) },
            ),
        )
    }

    val Edit: ImageVector by lazy {
        icon("Edit") {
            moveTo(16.5f, 4f)
            lineTo(20f, 7.5f)
            lineTo(8.5f, 19f)
            horizontalLineTo(4f)
            verticalLineTo(14.5f)
            close()
        }
    }

    val Delete: ImageVector by lazy {
        multiStrokeIcon(
            "Delete",
            listOf(
                { moveTo(4f, 7f); horizontalLineTo(20f) },
                { moveTo(9f, 7f); verticalLineTo(4.5f); horizontalLineTo(15f); verticalLineTo(7f) },
                { moveTo(6.5f, 7f); lineTo(7.5f, 19.5f); horizontalLineTo(16.5f); lineTo(17.5f, 7f) },
            ),
        )
    }

    val Copy: ImageVector by lazy {
        multiStrokeIcon(
            "Copy",
            listOf(
                {
                    moveTo(9f, 9f); horizontalLineTo(19f); verticalLineTo(20f); horizontalLineTo(9f); close()
                },
                {
                    moveTo(5f, 15f); verticalLineTo(5f); horizontalLineTo(15f)
                },
            ),
        )
    }

    val Download: ImageVector by lazy {
        multiStrokeIcon(
            "Download",
            listOf(
                { moveTo(12f, 4f); verticalLineTo(15f) },
                { moveTo(7.5f, 11f); lineTo(12f, 15.5f); lineTo(16.5f, 11f) },
                { moveTo(4.5f, 19f); horizontalLineTo(19.5f) },
            ),
        )
    }

    val Upload: ImageVector by lazy {
        multiStrokeIcon(
            "Upload",
            listOf(
                { moveTo(12f, 15.5f); verticalLineTo(4.5f) },
                { moveTo(7.5f, 8.5f); lineTo(12f, 4f); lineTo(16.5f, 8.5f) },
                { moveTo(4.5f, 19.5f); horizontalLineTo(19.5f) },
            ),
        )
    }

    val ChevronDown: ImageVector by lazy {
        icon("ChevronDown") {
            moveTo(6f, 9.5f)
            lineTo(12f, 15.5f)
            lineTo(18f, 9.5f)
        }
    }

    val MoreVert: ImageVector by lazy {
        ImageVector.Builder(
            name = "MoreVert",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            for (cy in listOf(6f, 12f, 18f)) {
                path(fill = stroke, pathFillType = PathFillType.NonZero) {
                    moveTo(12f, cy - 1.4f)
                    arcTo(1.4f, 1.4f, 0f, true, false, 12f, cy + 1.4f)
                    arcTo(1.4f, 1.4f, 0f, true, false, 12f, cy - 1.4f)
                    close()
                }
            }
        }.build()
    }

    val Work: ImageVector by lazy {
        multiStrokeIcon(
            "Work",
            listOf(
                { moveTo(4f, 7.5f); horizontalLineTo(20f); verticalLineTo(19f); horizontalLineTo(4f); close() },
                { moveTo(9f, 7.5f); verticalLineTo(5f); horizontalLineTo(15f); verticalLineTo(7.5f) },
                { moveTo(4f, 12.5f); horizontalLineTo(20f) },
            ),
        )
    }

    val Travel: ImageVector by lazy {
        multiStrokeIcon(
            "Travel",
            listOf(
                { moveTo(12f, 3f); arcTo(9f, 9f, 0f, true, false, 12f, 21f); arcTo(9f, 9f, 0f, true, false, 12f, 3f) },
                { moveTo(3.5f, 12f); horizontalLineTo(20.5f) },
                { moveTo(12f, 3f); curveTo(14.8f, 6.5f, 14.8f, 17.5f, 12f, 21f) },
                { moveTo(12f, 3f); curveTo(9.2f, 6.5f, 9.2f, 17.5f, 12f, 21f) },
            ),
        )
    }

    val Star: ImageVector by lazy {
        icon("Star") {
            moveTo(12f, 3.5f)
            lineTo(14.7f, 9f)
            lineTo(20.8f, 9.8f)
            lineTo(16.3f, 14f)
            lineTo(17.5f, 20f)
            lineTo(12f, 17f)
            lineTo(6.5f, 20f)
            lineTo(7.7f, 14f)
            lineTo(3.2f, 9.8f)
            lineTo(9.3f, 9f)
            close()
        }
    }

    val Game: ImageVector by lazy {
        multiStrokeIcon(
            "Game",
            listOf(
                {
                    moveTo(6.5f, 8.5f); horizontalLineTo(17.5f)
                    arcTo(3.5f, 3.5f, 0f, false, true, 21f, 12f)
                    lineTo(20f, 16.5f)
                    arcTo(2.2f, 2.2f, 0f, false, true, 16.2f, 17.5f)
                    lineTo(14.5f, 15.5f)
                    horizontalLineTo(9.5f)
                    lineTo(7.8f, 17.5f)
                    arcTo(2.2f, 2.2f, 0f, false, true, 4f, 16.5f)
                    lineTo(3f, 12f)
                    arcTo(3.5f, 3.5f, 0f, false, true, 6.5f, 8.5f)
                    close()
                },
                { moveTo(7.5f, 10.8f); verticalLineTo(13.6f) },
                { moveTo(6.1f, 12.2f); horizontalLineTo(8.9f) },
                { moveTo(16f, 11.5f); lineTo(16.01f, 11.5f) },
                { moveTo(17.5f, 13f); lineTo(17.51f, 13f) },
            ),
        )
    }

    val Bolt: ImageVector by lazy {
        icon("Bolt") {
            moveTo(13.2f, 3f)
            lineTo(5.5f, 13.5f)
            horizontalLineTo(11.5f)
            lineTo(10.5f, 21f)
            lineTo(18.5f, 10.5f)
            horizontalLineTo(12.5f)
            close()
        }
    }

    val BrandShield: ImageVector by lazy {
        multiStrokeIcon(
            "BrandShield",
            listOf(
                {
                    moveTo(12f, 2.5f)
                    lineTo(19.5f, 5.2f)
                    verticalLineTo(11.3f)
                    curveTo(19.5f, 16.2f, 16.3f, 20.1f, 12f, 21.5f)
                    curveTo(7.7f, 20.1f, 4.5f, 16.2f, 4.5f, 11.3f)
                    verticalLineTo(5.2f)
                    close()
                },
                {
                    moveTo(9.8f, 11.2f)
                    verticalLineTo(9.4f)
                    curveTo(9.8f, 8.0f, 10.8f, 7.0f, 12.1f, 7.0f)
                    curveTo(13.1f, 7.0f, 14.0f, 7.7f, 14.3f, 8.6f)
                },
                {
                    moveTo(9.0f, 11.4f)
                    horizontalLineTo(15.0f)
                    arcTo(1.0f, 1.0f, 0f, false, true, 16.0f, 12.4f)
                    verticalLineTo(16.0f)
                    arcTo(1.0f, 1.0f, 0f, false, true, 15.0f, 17.0f)
                    horizontalLineTo(9.0f)
                    arcTo(1.0f, 1.0f, 0f, false, true, 8.0f, 16.0f)
                    verticalLineTo(12.4f)
                    arcTo(1.0f, 1.0f, 0f, false, true, 9.0f, 11.4f)
                    close()
                },
                {
                    moveTo(12f, 13.6f)
                    verticalLineTo(15.0f)
                },
            ),
        )
    }

    val ArrowBack: ImageVector by lazy {
        multiStrokeIcon(
            "ArrowBack",
            listOf(
                { moveTo(19f, 12f); horizontalLineTo(5f) },
                { moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f) },
            ),
        )
    }

    val Close: ImageVector by lazy {
        multiStrokeIcon(
            "Close",
            listOf(
                { moveTo(6f, 6f); lineTo(18f, 18f) },
                { moveTo(18f, 6f); lineTo(6f, 18f) },
            ),
        )
    }

    val OpenFull: ImageVector by lazy {
        multiStrokeIcon(
            "OpenFull",
            listOf(
                { moveTo(14.5f, 4.5f); horizontalLineTo(19.5f); verticalLineTo(9.5f) },
                { moveTo(19.5f, 4.5f); lineTo(13.5f, 10.5f) },
                { moveTo(9.5f, 19.5f); horizontalLineTo(4.5f); verticalLineTo(14.5f) },
                { moveTo(4.5f, 19.5f); lineTo(10.5f, 13.5f) },
            ),
        )
    }

    fun forProfileIcon(profileIcon: ProfileIcon): ImageVector = when (profileIcon) {
        ProfileIcon.HOME -> Home
        ProfileIcon.MOBILE -> Cellular
        ProfileIcon.WORK -> Work
        ProfileIcon.TRAVEL -> Travel
        ProfileIcon.STAR -> Star
        ProfileIcon.GAME -> Game
        ProfileIcon.SHIELD -> Service
        ProfileIcon.BOLT -> Bolt
    }
}
