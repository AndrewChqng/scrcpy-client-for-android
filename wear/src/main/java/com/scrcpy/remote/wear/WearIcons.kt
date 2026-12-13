package com.scrcpy.remote.wear

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Subset of Material icons used by the Wear OS app, inlined so `:wear` only depends on
 * `material-icons-core` instead of `material-icons-extended`.
 */
internal object WearIcons {
    private val black = SolidColor(Color.Black)

    private fun icon(name: String, block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).path(fill = black, pathBuilder = block).build()

    val PhoneAndroid: ImageVector by lazy {
        icon("PhoneAndroid") {
            moveTo(16f, 1f); horizontalLineTo(8f); curveTo(6.34f, 1f, 5f, 2.34f, 5f, 4f); verticalLineTo(20f)
            curveTo(5f, 21.66f, 6.34f, 23f, 8f, 23f); horizontalLineTo(16f); curveTo(17.66f, 23f, 19f, 21.66f, 19f, 20f)
            verticalLineTo(4f); curveTo(19f, 2.34f, 17.66f, 1f, 16f, 1f); close()
            moveTo(14f, 21f); horizontalLineTo(10f); verticalLineToRelative(-1f); horizontalLineToRelative(4f); verticalLineToRelative(1f); close()
            moveTo(17.25f, 18f); horizontalLineTo(6.75f); verticalLineTo(4f); horizontalLineToRelative(10.5f); verticalLineToRelative(14f); close()
        }
    }

    val Wifi: ImageVector by lazy {
        icon("Wifi") {
            moveTo(1f, 9f); lineToRelative(2f, 2f); curveToRelative(4.97f, -4.97f, 13.03f, -4.97f, 18f, 0f)
            lineToRelative(2f, -2f); curveTo(16.93f, 2.93f, 7.08f, 2.93f, 1f, 9f); close()
            moveTo(9f, 17f); lineToRelative(3f, 3f); lineToRelative(3f, -3f)
            curveToRelative(-1.65f, -1.66f, -4.34f, -1.66f, -6f, 0f); close()
            moveTo(5f, 13f); lineToRelative(2f, 2f); curveToRelative(2.76f, -2.76f, 7.24f, -2.76f, 10f, 0f)
            lineToRelative(2f, -2f); curveTo(15.14f, 9.14f, 8.87f, 9.14f, 5f, 13f); close()
        }
    }

    val Link: ImageVector by lazy {
        icon("Link") {
            moveTo(3.9f, 12f); curveToRelative(0f, -1.71f, 1.39f, -3.1f, 3.1f, -3.1f); horizontalLineToRelative(4f); verticalLineTo(7f); horizontalLineTo(7f)
            curveToRelative(-2.76f, 0f, -5f, 2.24f, -5f, 5f); reflectiveCurveToRelative(2.24f, 5f, 5f, 5f); horizontalLineToRelative(4f); verticalLineToRelative(-1.9f); horizontalLineTo(7f)
            curveToRelative(-1.71f, 0f, -3.1f, -1.39f, -3.1f, -3.1f); close()
            moveTo(8f, 13f); horizontalLineToRelative(8f); verticalLineToRelative(-2f); horizontalLineTo(8f); verticalLineToRelative(2f); close()
            moveTo(17f, 7f); horizontalLineToRelative(-4f); verticalLineToRelative(1.9f); horizontalLineToRelative(4f)
            curveToRelative(1.71f, 0f, 3.1f, 1.39f, 3.1f, 3.1f); reflectiveCurveToRelative(-1.39f, 3.1f, -3.1f, 3.1f)
            horizontalLineToRelative(-4f); verticalLineTo(17f); horizontalLineToRelative(4f)
            curveToRelative(2.76f, 0f, 5f, -2.24f, 5f, -5f); reflectiveCurveToRelative(-2.24f, -5f, -5f, -5f); close()
        }
    }

    val Tune: ImageVector by lazy {
        icon("Tune") {
            moveTo(3f, 17f); verticalLineToRelative(2f); horizontalLineToRelative(6f); verticalLineToRelative(-2f); horizontalLineTo(3f); close()
            moveTo(3f, 5f); verticalLineToRelative(2f); horizontalLineToRelative(10f); verticalLineTo(5f); horizontalLineTo(3f); close()
            moveTo(13f, 21f); verticalLineToRelative(-2f); horizontalLineToRelative(8f); verticalLineToRelative(-2f); horizontalLineToRelative(-8f)
            verticalLineToRelative(-2f); horizontalLineToRelative(-2f); verticalLineToRelative(6f); horizontalLineToRelative(2f); close()
            moveTo(7f, 9f); verticalLineToRelative(2f); horizontalLineTo(3f); verticalLineToRelative(2f); horizontalLineToRelative(4f)
            verticalLineToRelative(2f); horizontalLineToRelative(2f); verticalLineTo(9f); horizontalLineTo(7f); close()
            moveTo(21f, 13f); verticalLineToRelative(-2f); horizontalLineTo(11f); verticalLineToRelative(2f); horizontalLineToRelative(10f); close()
            moveTo(15f, 9f); horizontalLineToRelative(2f); verticalLineTo(7f); horizontalLineToRelative(4f); verticalLineTo(5f)
            horizontalLineToRelative(-4f); verticalLineTo(3f); horizontalLineToRelative(-2f); verticalLineToRelative(6f); close()
        }
    }

    val Speed: ImageVector by lazy {
        icon("Speed") {
            moveTo(20.38f, 8.57f); lineToRelative(-1.23f, 1.85f); curveToRelative(0.55f, 1.15f, 0.85f, 2.45f, 0.85f, 3.83f)
            curveToRelative(0f, 1.1f, -0.2f, 2.15f, -0.57f, 3.12f); horizontalLineTo(4.57f)
            curveTo(4.2f, 16.4f, 4f, 15.35f, 4f, 14.25f); curveToRelative(0f, -4.42f, 3.58f, -8f, 8f, -8f)
            curveToRelative(1.38f, 0f, 2.68f, 0.35f, 3.82f, 0.96f); lineToRelative(1.85f, -1.23f)
            curveTo(16.05f, 4.74f, 14.11f, 4.25f, 12f, 4.25f); curveToRelative(-5.52f, 0f, -10f, 4.48f, -10f, 10f)
            curveToRelative(0f, 1.83f, 0.49f, 3.55f, 1.35f, 5.03f); curveToRelative(0.35f, 0.6f, 0.99f, 0.97f, 1.68f, 0.97f)
            horizontalLineToRelative(13.94f); curveToRelative(0.69f, 0f, 1.33f, -0.37f, 1.68f, -0.97f)
            curveTo(21.51f, 17.8f, 22f, 16.08f, 22f, 14.25f); curveToRelative(0f, -2.07f, -0.63f, -3.99f, -1.62f, -5.68f); close()
            moveTo(10.59f, 15.66f); curveToRelative(0.78f, 0.78f, 2.05f, 0.78f, 2.83f, 0f)
            lineToRelative(5.66f, -8.49f); lineToRelative(-8.49f, 5.66f)
            curveToRelative(-0.78f, 0.78f, -0.78f, 2.05f, 0f, 2.83f); close()
        }
    }

    val AspectRatio: ImageVector by lazy {
        icon("AspectRatio") {
            moveTo(19f, 12f); horizontalLineToRelative(-2f); verticalLineToRelative(3f); horizontalLineToRelative(-3f); verticalLineToRelative(2f)
            horizontalLineToRelative(5f); verticalLineToRelative(-5f); close()
            moveTo(7f, 9f); horizontalLineToRelative(3f); verticalLineTo(7f); horizontalLineTo(5f); verticalLineToRelative(5f)
            horizontalLineToRelative(2f); verticalLineTo(9f); close()
            moveTo(21f, 3f); horizontalLineTo(3f); curveTo(1.9f, 3f, 1f, 3.9f, 1f, 5f); verticalLineToRelative(14f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f); horizontalLineToRelative(18f); curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineTo(5f); curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f); close()
            moveTo(21f, 19.01f); horizontalLineTo(3f); verticalLineTo(4.99f); horizontalLineToRelative(18f); verticalLineToRelative(14.02f); close()
        }
    }

    val PhotoSizeSelectLarge: ImageVector by lazy {
        icon("PhotoSizeSelectLarge") {
            moveTo(21f, 15f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineToRelative(-2f); close()
            moveTo(21f, 11f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineToRelative(-2f); close()
            moveTo(23f, 19f); horizontalLineToRelative(-2f); verticalLineToRelative(2f); curveToRelative(1f, 0f, 2f, -1f, 2f, -2f); close()
            moveTo(13f, 3f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineToRelative(-2f); close()
            moveTo(21f, 7f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineToRelative(-2f); close()
            moveTo(21f, 3f); verticalLineToRelative(2f); horizontalLineToRelative(2f); curveToRelative(0f, -1f, -1f, -2f, -2f, -2f); close()
            moveTo(1f, 7f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineTo(1f); close()
            moveTo(17f, 3f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineToRelative(-2f); close()
            moveTo(17f, 19f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineToRelative(-2f); close()
            moveTo(3f, 3f); curveTo(2f, 3f, 1f, 4f, 1f, 5f); horizontalLineToRelative(2f); verticalLineTo(3f); close()
            moveTo(9f, 3f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineTo(9f); close()
            moveTo(5f, 3f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineTo(5f); close()
            moveTo(1f, 11f); verticalLineToRelative(8f); curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f); horizontalLineToRelative(12f); verticalLineTo(11f); horizontalLineTo(1f); close()
            moveTo(3f, 19f); lineToRelative(2.5f, -3.21f); lineToRelative(1.79f, 2.15f); lineToRelative(2.5f, -3.22f); lineTo(13f, 19f); horizontalLineTo(3f); close()
        }
    }

    val VideoSettings: ImageVector by lazy {
        icon("VideoSettings") {
            moveTo(3f, 6f); horizontalLineToRelative(18f); verticalLineToRelative(5f); horizontalLineToRelative(2f); verticalLineTo(6f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f); horizontalLineTo(3f); curveTo(1.9f, 4f, 1f, 4.9f, 1f, 6f)
            verticalLineToRelative(12f); curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f); horizontalLineToRelative(9f); verticalLineToRelative(-2f)
            horizontalLineTo(3f); verticalLineTo(6f); close()
            moveTo(10f, 8f); verticalLineToRelative(8f); lineToRelative(5f, -4f); close()
            moveTo(22.5f, 17f); horizontalLineToRelative(-1.1f); curveToRelative(-0.1f, -0.3f, -0.2f, -0.6f, -0.4f, -0.8f)
            lineToRelative(0.8f, -0.8f); lineToRelative(-1.4f, -1.4f); lineToRelative(-0.8f, 0.8f)
            curveToRelative(-0.2f, -0.2f, -0.5f, -0.3f, -0.8f, -0.4f); verticalLineTo(13.3f); horizontalLineToRelative(-2f)
            verticalLineToRelative(1.1f); curveToRelative(-0.3f, 0.1f, -0.6f, 0.2f, -0.8f, 0.4f); lineToRelative(-0.8f, -0.8f)
            lineToRelative(-1.4f, 1.4f); lineToRelative(0.8f, 0.8f); curveToRelative(-0.2f, 0.2f, -0.3f, 0.5f, -0.4f, 0.8f)
            horizontalLineTo(13f); verticalLineToRelative(2f); horizontalLineToRelative(1.1f); curveToRelative(0.1f, 0.3f, 0.2f, 0.6f, 0.4f, 0.8f)
            lineToRelative(-0.8f, 0.8f); lineToRelative(1.4f, 1.4f); lineToRelative(0.8f, -0.8f)
            curveToRelative(0.2f, 0.2f, 0.5f, 0.3f, 0.8f, 0.4f); verticalLineToRelative(1.1f); horizontalLineToRelative(2f)
            verticalLineToRelative(-1.1f); curveToRelative(0.3f, -0.1f, 0.6f, -0.2f, 0.8f, -0.4f); lineToRelative(0.8f, 0.8f)
            lineToRelative(1.4f, -1.4f); lineToRelative(-0.8f, -0.8f); curveToRelative(0.2f, -0.2f, 0.3f, -0.5f, 0.4f, -0.8f)
            horizontalLineToRelative(1.1f); verticalLineTo(17f); close()
            moveTo(17.75f, 19.25f); curveToRelative(-0.69f, 0f, -1.25f, -0.56f, -1.25f, -1.25f)
            reflectiveCurveToRelative(0.56f, -1.25f, 1.25f, -1.25f); reflectiveCurveToRelative(1.25f, 0.56f, 1.25f, 1.25f)
            reflectiveCurveToRelative(-0.56f, 1.25f, -1.25f, 1.25f); close()
        }
    }

    val Remove: ImageVector by lazy {
        icon("Remove") {
            moveTo(19f, 13f); horizontalLineTo(5f); verticalLineToRelative(-2f); horizontalLineToRelative(14f); verticalLineToRelative(2f); close()
        }
    }

    val ZoomIn: ImageVector by lazy {
        icon("ZoomIn") {
            moveTo(15.5f, 14f); horizontalLineToRelative(-0.79f); lineToRelative(-0.28f, -0.27f)
            curveTo(15.41f, 12.59f, 16f, 11.11f, 16f, 9.5f); curveTo(16f, 5.91f, 13.09f, 3f, 9.5f, 3f)
            reflectiveCurveTo(3f, 5.91f, 3f, 9.5f); reflectiveCurveTo(5.91f, 16f, 9.5f, 16f)
            curveToRelative(1.61f, 0f, 3.09f, -0.59f, 4.23f, -1.57f); lineToRelative(0.27f, 0.28f); verticalLineToRelative(0.79f)
            lineToRelative(5f, 4.99f); lineTo(20.49f, 19f); lineToRelative(-4.99f, -5f); close()
            moveTo(9.5f, 14f); curveTo(7.01f, 14f, 5f, 11.99f, 5f, 9.5f); reflectiveCurveTo(7.01f, 5f, 9.5f, 5f)
            reflectiveCurveTo(14f, 7.01f, 14f, 9.5f); reflectiveCurveTo(11.99f, 14f, 9.5f, 14f); close()
            moveTo(12f, 10f); horizontalLineToRelative(-2f); verticalLineToRelative(2f); horizontalLineTo(9f); verticalLineToRelative(-2f)
            horizontalLineTo(7f); verticalLineTo(9f); horizontalLineToRelative(2f); verticalLineTo(7f); horizontalLineToRelative(1f)
            verticalLineToRelative(2f); horizontalLineToRelative(2f); verticalLineToRelative(1f); close()
        }
    }

    val Mouse: ImageVector by lazy {
        icon("Mouse") {
            moveTo(13f, 1.07f); verticalLineTo(9f); horizontalLineToRelative(7f)
            curveToRelative(0f, -4.08f, -3.05f, -7.44f, -7f, -7.93f); close()
            moveTo(4f, 15f); curveToRelative(0f, 4.42f, 3.58f, 8f, 8f, 8f); reflectiveCurveToRelative(8f, -3.58f, 8f, -8f)
            verticalLineToRelative(-4f); horizontalLineTo(4f); verticalLineToRelative(4f); close()
            moveTo(11f, 1.07f); curveTo(7.05f, 1.56f, 4f, 4.92f, 4f, 9f); horizontalLineToRelative(7f); verticalLineTo(1.07f); close()
        }
    }

    val PowerSettingsNew: ImageVector by lazy {
        icon("PowerSettingsNew") {
            moveTo(13f, 3f); horizontalLineToRelative(-2f); verticalLineToRelative(10f); horizontalLineToRelative(2f); verticalLineTo(3f); close()
            moveTo(17.83f, 5.17f); lineToRelative(-1.42f, 1.42f)
            curveTo(17.99f, 7.86f, 19f, 9.81f, 19f, 12f); curveToRelative(0f, 3.87f, -3.13f, 7f, -7f, 7f)
            reflectiveCurveToRelative(-7f, -3.13f, -7f, -7f); curveToRelative(0f, -2.19f, 1.01f, -4.14f, 2.58f, -5.42f)
            lineTo(6.17f, 5.17f); curveTo(4.23f, 6.82f, 3f, 9.26f, 3f, 12f); curveToRelative(0f, 4.97f, 4.03f, 9f, 9f, 9f)
            reflectiveCurveToRelative(9f, -4.03f, 9f, -9f); curveToRelative(0f, -2.74f, -1.23f, -5.18f, -3.17f, -6.83f); close()
        }
    }

    val MoreHoriz: ImageVector by lazy {
        icon("MoreHoriz") {
            moveTo(6f, 10f); curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f); reflectiveCurveToRelative(0.9f, 2f, 2f, 2f)
            reflectiveCurveToRelative(2f, -0.9f, 2f, -2f); reflectiveCurveToRelative(-0.9f, -2f, -2f, -2f); close()
            moveTo(18f, 10f); curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f); reflectiveCurveToRelative(0.9f, 2f, 2f, 2f)
            reflectiveCurveToRelative(2f, -0.9f, 2f, -2f); reflectiveCurveToRelative(-0.9f, -2f, -2f, -2f); close()
            moveTo(12f, 10f); curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f); reflectiveCurveToRelative(0.9f, 2f, 2f, 2f)
            reflectiveCurveToRelative(2f, -0.9f, 2f, -2f); reflectiveCurveToRelative(-0.9f, -2f, -2f, -2f); close()
        }
    }

    val Apps: ImageVector by lazy {
        icon("Apps") {
            moveTo(4f, 8f); horizontalLineToRelative(4f); verticalLineTo(4f); horizontalLineTo(4f); verticalLineToRelative(4f); close()
            moveTo(10f, 20f); horizontalLineToRelative(4f); verticalLineToRelative(-4f); horizontalLineToRelative(-4f); verticalLineToRelative(4f); close()
            moveTo(4f, 20f); horizontalLineToRelative(4f); verticalLineToRelative(-4f); horizontalLineTo(4f); verticalLineToRelative(4f); close()
            moveTo(4f, 14f); horizontalLineToRelative(4f); verticalLineToRelative(-4f); horizontalLineTo(4f); verticalLineToRelative(4f); close()
            moveTo(10f, 14f); horizontalLineToRelative(4f); verticalLineToRelative(-4f); horizontalLineToRelative(-4f); verticalLineToRelative(4f); close()
            moveTo(16f, 4f); verticalLineToRelative(4f); horizontalLineToRelative(4f); verticalLineTo(4f); horizontalLineToRelative(-4f); close()
            moveTo(10f, 8f); horizontalLineToRelative(4f); verticalLineTo(4f); horizontalLineToRelative(-4f); verticalLineToRelative(4f); close()
            moveTo(16f, 14f); horizontalLineToRelative(4f); verticalLineToRelative(-4f); horizontalLineToRelative(-4f); verticalLineToRelative(4f); close()
            moveTo(16f, 20f); horizontalLineToRelative(4f); verticalLineToRelative(-4f); horizontalLineToRelative(-4f); verticalLineToRelative(4f); close()
        }
    }
}
