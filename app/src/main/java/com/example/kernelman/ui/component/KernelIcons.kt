package com.example.kernelman.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Lightweight, crisp 24dp Material-style vector icons so KernelMan has a unified visual language
 * without pulling in the multi-MB material-icons-extended artifact.
 */
object KernelIcons {
  private fun icon(
    name: String,
    fillType: PathFillType = PathFillType.NonZero,
    block: PathBuilder.() -> Unit,
  ): ImageVector =
    ImageVector
      .Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
      ).apply {
        path(
          fill = SolidColor(Color.Black),
          pathFillType = fillType,
          strokeLineCap = StrokeCap.Round,
          strokeLineJoin = StrokeJoin.Round,
          pathBuilder = block,
        )
      }.build()

  // --- Navigation: Home (Filled & Outlined) ---
  val HomeFilled: ImageVector by lazy {
    icon("HomeFilled") {
      moveTo(10.8f, 3.2f)
      curveTo(11.5f, 2.65f, 12.5f, 2.65f, 13.2f, 3.2f)
      lineTo(20.2f, 8.7f)
      curveTo(20.7f, 9.09f, 21f, 9.7f, 21f, 10.35f)
      verticalLineTo(19f)
      curveTo(21f, 20.1f, 20.1f, 21f, 19f, 21f)
      horizontalLineTo(15f)
      curveTo(14.45f, 21f, 14f, 20.55f, 14f, 20f)
      verticalLineTo(15f)
      curveTo(14f, 14.45f, 13.55f, 14f, 13f, 14f)
      horizontalLineTo(11f)
      curveTo(10.45f, 14f, 10f, 14.45f, 10f, 15f)
      verticalLineTo(20f)
      curveTo(10f, 20.55f, 9.55f, 21f, 9f, 21f)
      horizontalLineTo(5f)
      curveTo(3.9f, 21f, 3f, 20.1f, 3f, 19f)
      verticalLineTo(10.35f)
      curveTo(3f, 9.7f, 3.3f, 9.09f, 3.8f, 8.7f)
      close()
    }
  }

  val HomeOutlined: ImageVector by lazy {
    icon("HomeOutlined", PathFillType.EvenOdd) {
      moveTo(10.8f, 3.2f)
      curveTo(11.5f, 2.65f, 12.5f, 2.65f, 13.2f, 3.2f)
      lineTo(20.2f, 8.7f)
      curveTo(20.7f, 9.09f, 21f, 9.7f, 21f, 10.35f)
      verticalLineTo(19f)
      curveTo(21f, 20.1f, 20.1f, 21f, 19f, 21f)
      horizontalLineTo(15f)
      curveTo(14.45f, 21f, 14f, 20.55f, 14f, 20f)
      verticalLineTo(15f)
      horizontalLineTo(10f)
      verticalLineTo(20f)
      curveTo(10f, 20.55f, 9.55f, 21f, 9f, 21f)
      horizontalLineTo(5f)
      curveTo(3.9f, 21f, 3f, 20.1f, 3f, 19f)
      verticalLineTo(10.35f)
      curveTo(3f, 9.7f, 3.3f, 9.09f, 3.8f, 8.7f)
      close()
      moveTo(12f, 4.78f)
      lineTo(5f, 10.28f)
      verticalLineTo(19f)
      horizontalLineTo(8f)
      verticalLineTo(14f)
      curveTo(8f, 13.45f, 8.45f, 13f, 9f, 13f)
      horizontalLineTo(15f)
      curveTo(15.55f, 13f, 16f, 13.45f, 16f, 14f)
      verticalLineTo(19f)
      horizontalLineTo(19f)
      verticalLineTo(10.28f)
      close()
    }
  }

  // --- Navigation: Monitor / Sensors (Filled & Outlined) ---
  val MonitorFilled: ImageVector by lazy {
    icon("MonitorFilled", PathFillType.EvenOdd) {
      // Rounded monitor / pulse tile
      moveTo(5f, 3f)
      horizontalLineTo(19f)
      curveTo(20.66f, 3f, 22f, 4.34f, 22f, 6f)
      verticalLineTo(18f)
      curveTo(22f, 19.66f, 20.66f, 21f, 19f, 21f)
      horizontalLineTo(5f)
      curveTo(3.34f, 21f, 2f, 19.66f, 2f, 18f)
      verticalLineTo(6f)
      curveTo(2f, 4.34f, 3.34f, 3f, 5f, 3f)
      close()
      // Cutout pulse line inside
      moveTo(5.5f, 12.75f)
      horizontalLineTo(8.1f)
      lineTo(9.85f, 9.2f)
      curveTo(10.18f, 8.53f, 11.15f, 8.59f, 11.4f, 9.29f)
      lineTo(13.15f, 14.15f)
      lineTo(14.55f, 11.45f)
      curveTo(14.72f, 11.12f, 15.06f, 10.92f, 15.43f, 10.92f)
      horizontalLineTo(18.5f)
      curveTo(19.05f, 10.92f, 19.5f, 11.37f, 19.5f, 11.92f)
      curveTo(19.5f, 12.47f, 19.05f, 12.92f, 18.5f, 12.92f)
      horizontalLineTo(16.03f)
      lineTo(14.08f, 16.67f)
      curveTo(13.73f, 17.34f, 12.75f, 17.27f, 12.51f, 16.56f)
      lineTo(10.72f, 11.6f)
      lineTo(9.62f, 13.84f)
      curveTo(9.45f, 14.18f, 9.1f, 14.4f, 8.72f, 14.4f)
      horizontalLineTo(5.5f)
      curveTo(4.95f, 14.4f, 4.5f, 13.95f, 4.5f, 13.4f)
      curveTo(4.5f, 13.04f, 4.95f, 12.75f, 5.5f, 12.75f)
      close()
    }
  }

  val MonitorOutlined: ImageVector by lazy {
    icon("MonitorOutlined") {
      // Frame
      moveTo(5f, 3f)
      horizontalLineTo(19f)
      curveTo(20.66f, 3f, 22f, 4.34f, 22f, 6f)
      verticalLineTo(18f)
      curveTo(22f, 19.66f, 20.66f, 21f, 19f, 21f)
      horizontalLineTo(5f)
      curveTo(3.34f, 21f, 2f, 19.66f, 2f, 18f)
      verticalLineTo(6f)
      curveTo(2f, 4.34f, 3.34f, 3f, 5f, 3f)
      close()
      moveTo(5f, 5f)
      curveTo(4.45f, 5f, 4f, 5.45f, 4f, 6f)
      verticalLineTo(18f)
      curveTo(4f, 18.55f, 4.45f, 19f, 5f, 19f)
      horizontalLineTo(19f)
      curveTo(19.55f, 19f, 20f, 18.55f, 20f, 18f)
      verticalLineTo(6f)
      curveTo(20f, 5.45f, 19.55f, 5f, 19f, 5f)
      close()
      // Pulse inside
      moveTo(6f, 13f)
      horizontalLineTo(8.38f)
      lineTo(9.88f, 9.76f)
      curveTo(10.22f, 9.04f, 11.25f, 9.1f, 11.51f, 9.85f)
      lineTo(13.18f, 14.62f)
      lineTo(14.32f, 12.22f)
      curveTo(14.48f, 11.88f, 14.82f, 11.66f, 15.2f, 11.66f)
      horizontalLineTo(18f)
      curveTo(18.55f, 11.66f, 19f, 12.11f, 19f, 12.66f)
      curveTo(19f, 13.21f, 18.55f, 13.66f, 18f, 13.66f)
      horizontalLineTo(15.83f)
      lineTo(14.12f, 17.24f)
      curveTo(13.78f, 17.95f, 12.75f, 17.89f, 12.49f, 17.14f)
      lineTo(10.82f, 12.38f)
      lineTo(9.88f, 14.42f)
      curveTo(9.72f, 14.77f, 9.37f, 15f, 8.98f, 15f)
      horizontalLineTo(6f)
      curveTo(5.45f, 15f, 5f, 14.55f, 5f, 14f)
      curveTo(5f, 13.45f, 5.45f, 13f, 6f, 13f)
      close()
    }
  }

  // --- Navigation: Battery Bypass (Filled & Outlined) ---
  val BypassFilled: ImageVector by lazy {
    icon("BypassFilled", PathFillType.EvenOdd) {
      // Terminal
      moveTo(9.5f, 2f)
      horizontalLineTo(14.5f)
      curveTo(14.78f, 2f, 15f, 2.22f, 15f, 2.5f)
      verticalLineTo(4f)
      horizontalLineTo(9f)
      verticalLineTo(2.5f)
      curveTo(9f, 2.22f, 9.22f, 2f, 9.5f, 2f)
      close()
      // Solid body
      moveTo(7f, 4f)
      horizontalLineTo(17f)
      curveTo(18.1f, 4f, 19f, 4.9f, 19f, 6f)
      verticalLineTo(20f)
      curveTo(19f, 21.1f, 18.1f, 22f, 17f, 22f)
      horizontalLineTo(7f)
      curveTo(5.9f, 22f, 5f, 21.1f, 5f, 20f)
      verticalLineTo(6f)
      curveTo(5f, 4.9f, 5.9f, 4f, 7f, 4f)
      close()
      // Cutout bolt
      moveTo(13.2f, 7.8f)
      lineTo(8.7f, 13.9f)
      horizontalLineTo(11.7f)
      lineTo(10.8f, 18.2f)
      lineTo(15.3f, 12.1f)
      horizontalLineTo(12.3f)
      close()
    }
  }

  val BypassOutlined: ImageVector by lazy {
    icon("BypassOutlined", PathFillType.EvenOdd) {
      // Terminal
      moveTo(9.5f, 2f)
      horizontalLineTo(14.5f)
      curveTo(14.78f, 2f, 15f, 2.22f, 15f, 2.5f)
      verticalLineTo(4f)
      horizontalLineTo(9f)
      verticalLineTo(2.5f)
      curveTo(9f, 2.22f, 9.22f, 2f, 9.5f, 2f)
      close()
      // Battery frame
      moveTo(7f, 4f)
      horizontalLineTo(17f)
      curveTo(18.1f, 4f, 19f, 4.9f, 19f, 6f)
      verticalLineTo(20f)
      curveTo(19f, 21.1f, 18.1f, 22f, 17f, 22f)
      horizontalLineTo(7f)
      curveTo(5.9f, 22f, 5f, 21.1f, 5f, 20f)
      verticalLineTo(6f)
      curveTo(5f, 4.9f, 5.9f, 4f, 7f, 4f)
      close()
      moveTo(7f, 6f)
      verticalLineTo(20f)
      horizontalLineTo(17f)
      verticalLineTo(6f)
      close()
      // Bolt
      moveTo(13.1f, 8f)
      lineTo(8.9f, 13.8f)
      horizontalLineTo(11.7f)
      lineTo(10.9f, 18f)
      lineTo(15.1f, 12.2f)
      horizontalLineTo(12.3f)
      close()
    }
  }

  // --- Common Actions ---
  val ArrowBack: ImageVector by lazy {
    icon("ArrowBack") {
      moveTo(19f, 11f)
      horizontalLineTo(7.83f)
      lineTo(12.71f, 6.12f)
      curveTo(13.1f, 5.73f, 13.1f, 5.09f, 12.71f, 4.7f)
      curveTo(12.32f, 4.31f, 11.69f, 4.31f, 11.3f, 4.7f)
      lineTo(4.71f, 11.29f)
      curveTo(4.32f, 11.68f, 4.32f, 12.31f, 4.71f, 12.7f)
      lineTo(11.3f, 19.29f)
      curveTo(11.69f, 19.68f, 12.32f, 19.68f, 12.71f, 19.29f)
      curveTo(13.1f, 18.9f, 13.1f, 18.27f, 12.71f, 17.88f)
      lineTo(7.83f, 13f)
      horizontalLineTo(19f)
      curveTo(19.55f, 13f, 20f, 12.55f, 20f, 12f)
      curveTo(20f, 11.45f, 19.55f, 11f, 19f, 11f)
      close()
    }
  }

  val Add: ImageVector by lazy {
    icon("Add") {
      moveTo(18f, 13f)
      horizontalLineTo(13f)
      verticalLineTo(18f)
      curveTo(13f, 18.55f, 12.55f, 19f, 12f, 19f)
      curveTo(11.45f, 19f, 11f, 18.55f, 11f, 18f)
      verticalLineTo(13f)
      horizontalLineTo(6f)
      curveTo(5.45f, 13f, 5f, 12.55f, 5f, 12f)
      curveTo(5f, 11.45f, 5.45f, 11f, 6f, 11f)
      horizontalLineTo(11f)
      verticalLineTo(6f)
      curveTo(11f, 5.45f, 11.45f, 5f, 12f, 5f)
      curveTo(12.55f, 5f, 13f, 5.45f, 13f, 6f)
      verticalLineTo(11f)
      horizontalLineTo(18f)
      curveTo(18.55f, 11f, 19f, 11.45f, 19f, 12f)
      curveTo(19f, 12.55f, 18.55f, 13f, 18f, 13f)
      close()
    }
  }

  val Settings: ImageVector by lazy {
    icon("Settings", PathFillType.EvenOdd) {
      moveTo(19.43f, 12.98f)
      curveTo(19.47f, 12.66f, 19.5f, 12.34f, 19.5f, 12f)
      curveTo(19.5f, 11.66f, 19.47f, 11.34f, 19.43f, 11.02f)
      lineTo(21.54f, 9.37f)
      curveTo(21.73f, 9.22f, 21.78f, 8.95f, 21.66f, 8.73f)
      lineTo(19.66f, 5.27f)
      curveTo(19.54f, 5.05f, 19.27f, 4.97f, 19.05f, 5.05f)
      lineTo(16.56f, 6.05f)
      curveTo(16.04f, 5.65f, 15.48f, 5.32f, 14.87f, 5.07f)
      lineTo(14.49f, 2.42f)
      curveTo(14.46f, 2.18f, 14.25f, 2f, 14f, 2f)
      horizontalLineTo(10f)
      curveTo(9.75f, 2f, 9.54f, 2.18f, 9.51f, 2.42f)
      lineTo(9.13f, 5.07f)
      curveTo(8.52f, 5.32f, 7.96f, 5.66f, 7.44f, 6.05f)
      lineTo(4.95f, 5.05f)
      curveTo(4.72f, 4.96f, 4.46f, 5.05f, 4.34f, 5.27f)
      lineTo(2.34f, 8.73f)
      curveTo(2.21f, 8.95f, 2.27f, 9.22f, 2.46f, 9.37f)
      lineTo(4.57f, 11.02f)
      curveTo(4.53f, 11.34f, 4.5f, 11.67f, 4.5f, 12f)
      curveTo(4.5f, 12.33f, 4.53f, 12.66f, 4.57f, 12.98f)
      lineTo(2.46f, 14.63f)
      curveTo(2.27f, 14.78f, 2.22f, 15.05f, 2.34f, 15.27f)
      lineTo(4.34f, 18.73f)
      curveTo(4.46f, 18.95f, 4.73f, 19.03f, 4.95f, 18.95f)
      lineTo(7.44f, 17.95f)
      curveTo(7.96f, 18.35f, 8.52f, 18.68f, 9.13f, 18.93f)
      lineTo(9.51f, 21.58f)
      curveTo(9.54f, 21.82f, 9.75f, 22f, 10f, 22f)
      horizontalLineTo(14f)
      curveTo(14.25f, 22f, 14.46f, 21.82f, 14.49f, 21.58f)
      lineTo(14.87f, 18.93f)
      curveTo(15.48f, 18.68f, 16.04f, 18.34f, 16.56f, 17.95f)
      lineTo(19.05f, 18.95f)
      curveTo(19.28f, 19.04f, 19.54f, 18.95f, 19.66f, 18.73f)
      lineTo(21.66f, 15.27f)
      curveTo(21.78f, 15.05f, 21.73f, 14.78f, 21.54f, 14.63f)
      close()
      moveTo(12f, 8.5f)
      curveTo(10.07f, 8.5f, 8.5f, 10.07f, 8.5f, 12f)
      curveTo(8.5f, 13.93f, 10.07f, 15.5f, 12f, 15.5f)
      curveTo(13.93f, 15.5f, 15.5f, 13.93f, 15.5f, 12f)
      curveTo(15.5f, 10.07f, 13.93f, 8.5f, 12f, 8.5f)
      close()
    }
  }

  val MoreVert: ImageVector by lazy {
    icon("MoreVert") {
      moveTo(12f, 8f)
      curveTo(13.1f, 8f, 14f, 7.1f, 14f, 6f)
      curveTo(14f, 4.9f, 13.1f, 4f, 12f, 4f)
      curveTo(10.9f, 4f, 10f, 4.9f, 10f, 6f)
      curveTo(10f, 7.1f, 10.9f, 8f, 12f, 8f)
      close()
      moveTo(12f, 10f)
      curveTo(10.9f, 10f, 10f, 10.9f, 10f, 12f)
      curveTo(10f, 13.1f, 10.9f, 14f, 12f, 14f)
      curveTo(13.1f, 14f, 14f, 13.1f, 14f, 12f)
      curveTo(14f, 10.9f, 13.1f, 10f, 12f, 10f)
      close()
      moveTo(12f, 16f)
      curveTo(10.9f, 16f, 10f, 16.9f, 10f, 18f)
      curveTo(10f, 19.1f, 10.9f, 20f, 12f, 20f)
      curveTo(13.1f, 20f, 14f, 19.1f, 14f, 18f)
      curveTo(14f, 16.9f, 13.1f, 16f, 12f, 16f)
      close()
    }
  }

  val Refresh: ImageVector by lazy {
    icon("Refresh") {
      moveTo(17.65f, 6.35f)
      curveTo(16.2f, 4.9f, 14.21f, 4f, 12f, 4f)
      curveTo(7.58f, 4f, 4.01f, 7.58f, 4.01f, 12f)
      curveTo(4.01f, 16.42f, 7.58f, 20f, 12f, 20f)
      curveTo(15.73f, 20f, 18.84f, 17.45f, 19.73f, 14f)
      horizontalLineTo(17.65f)
      curveTo(16.83f, 16.33f, 14.61f, 18f, 12f, 18f)
      curveTo(8.69f, 18f, 6f, 15.31f, 6f, 12f)
      curveTo(6f, 8.69f, 8.69f, 6f, 12f, 6f)
      curveTo(13.66f, 6f, 15.14f, 6.69f, 16.22f, 7.78f)
      lineTo(13f, 11f)
      horizontalLineTo(20f)
      verticalLineTo(4f)
      close()
    }
  }

  val Pause: ImageVector by lazy {
    icon("Pause") {
      moveTo(8f, 19f)
      curveTo(9.1f, 19f, 10f, 18.1f, 10f, 17f)
      verticalLineTo(7f)
      curveTo(10f, 5.9f, 9.1f, 5f, 8f, 5f)
      curveTo(6.9f, 5f, 6f, 5.9f, 6f, 7f)
      verticalLineTo(17f)
      curveTo(6f, 18.1f, 6.9f, 19f, 8f, 19f)
      close()
      moveTo(14f, 7f)
      verticalLineTo(17f)
      curveTo(14f, 18.1f, 14.9f, 19f, 16f, 19f)
      curveTo(17.1f, 19f, 18f, 18.1f, 18f, 17f)
      verticalLineTo(7f)
      curveTo(18f, 5.9f, 17.1f, 5f, 16f, 5f)
      curveTo(14.9f, 5f, 14f, 5.9f, 14f, 7f)
      close()
    }
  }

  val Play: ImageVector by lazy {
    icon("Play") {
      moveTo(8f, 6.82f)
      verticalLineTo(17.18f)
      curveTo(8f, 17.97f, 8.87f, 18.45f, 9.54f, 18.02f)
      lineTo(17.68f, 12.84f)
      curveTo(18.3f, 12.45f, 18.3f, 11.55f, 17.68f, 11.15f)
      lineTo(9.54f, 5.98f)
      curveTo(8.87f, 5.55f, 8f, 6.03f, 8f, 6.82f)
      close()
    }
  }

  val Search: ImageVector by lazy {
    icon("Search") {
      moveTo(15.5f, 14f)
      horizontalLineTo(14.71f)
      lineTo(14.43f, 13.73f)
      curveTo(15.41f, 12.59f, 16f, 11.11f, 16f, 9.5f)
      curveTo(16f, 5.91f, 13.09f, 3f, 9.5f, 3f)
      curveTo(5.91f, 3f, 3f, 5.91f, 3f, 9.5f)
      curveTo(3f, 13.09f, 5.91f, 16f, 9.5f, 16f)
      curveTo(11.11f, 16f, 12.59f, 15.41f, 13.73f, 14.43f)
      lineTo(14f, 14.71f)
      verticalLineTo(15.5f)
      lineTo(19f, 20.49f)
      lineTo(20.49f, 19f)
      close()
      moveTo(9.5f, 14f)
      curveTo(7.01f, 14f, 5f, 11.99f, 5f, 9.5f)
      curveTo(5f, 7.01f, 7.01f, 5f, 9.5f, 5f)
      curveTo(11.99f, 5f, 14f, 7.01f, 14f, 9.5f)
      curveTo(14f, 11.99f, 11.99f, 14f, 9.5f, 14f)
      close()
    }
  }

  val Close: ImageVector by lazy {
    icon("Close") {
      moveTo(18.3f, 5.71f)
      curveTo(17.91f, 5.32f, 17.28f, 5.32f, 16.89f, 5.71f)
      lineTo(12f, 10.59f)
      lineTo(7.11f, 5.7f)
      curveTo(6.72f, 5.31f, 6.09f, 5.31f, 5.7f, 5.7f)
      curveTo(5.31f, 6.09f, 5.31f, 6.72f, 5.7f, 7.11f)
      lineTo(10.59f, 12f)
      lineTo(5.7f, 16.89f)
      curveTo(5.31f, 17.28f, 5.31f, 17.91f, 5.7f, 18.3f)
      curveTo(6.09f, 18.69f, 6.72f, 18.69f, 7.11f, 18.3f)
      lineTo(12f, 13.41f)
      lineTo(16.89f, 18.3f)
      curveTo(17.28f, 18.69f, 17.91f, 18.69f, 18.3f, 18.3f)
      curveTo(18.69f, 17.91f, 18.69f, 17.28f, 18.3f, 16.89f)
      lineTo(13.41f, 12f)
      lineTo(18.3f, 7.11f)
      curveTo(18.68f, 6.73f, 18.68f, 6.09f, 18.3f, 5.71f)
      close()
    }
  }

  val ExpandMore: ImageVector by lazy {
    icon("ExpandMore") {
      moveTo(15.88f, 9.29f)
      lineTo(12f, 13.17f)
      lineTo(8.12f, 9.29f)
      curveTo(7.73f, 8.9f, 7.1f, 8.9f, 6.71f, 9.29f)
      curveTo(6.32f, 9.68f, 6.32f, 10.31f, 6.71f, 10.7f)
      lineTo(11.3f, 15.29f)
      curveTo(11.69f, 15.68f, 12.32f, 15.68f, 12.71f, 15.29f)
      lineTo(17.3f, 10.7f)
      curveTo(17.69f, 10.31f, 17.69f, 9.68f, 17.3f, 9.29f)
      curveTo(16.91f, 8.91f, 16.27f, 8.9f, 15.88f, 9.29f)
      close()
    }
  }

  val ExpandLess: ImageVector by lazy {
    icon("ExpandLess") {
      moveTo(11.29f, 8.71f)
      lineTo(6.7f, 13.3f)
      curveTo(6.31f, 13.69f, 6.31f, 14.32f, 6.7f, 14.71f)
      curveTo(7.09f, 15.1f, 7.72f, 15.1f, 8.11f, 14.71f)
      lineTo(12f, 10.83f)
      lineTo(15.88f, 14.71f)
      curveTo(16.27f, 15.1f, 16.9f, 15.1f, 17.29f, 14.71f)
      curveTo(17.68f, 14.32f, 17.68f, 13.69f, 17.29f, 13.3f)
      lineTo(12.7f, 8.71f)
      curveTo(12.32f, 8.32f, 11.68f, 8.32f, 11.29f, 8.71f)
      close()
    }
  }

  val Check: ImageVector by lazy {
    icon("Check") {
      moveTo(9f, 16.17f)
      lineTo(5.53f, 12.7f)
      curveTo(5.14f, 12.31f, 4.51f, 12.31f, 4.12f, 12.7f)
      curveTo(3.73f, 13.09f, 3.73f, 13.72f, 4.12f, 14.11f)
      lineTo(8.3f, 18.29f)
      curveTo(8.69f, 18.68f, 9.32f, 18.68f, 9.71f, 18.29f)
      lineTo(20.29f, 7.71f)
      curveTo(20.68f, 7.32f, 20.68f, 6.69f, 20.29f, 6.3f)
      curveTo(19.9f, 5.91f, 19.27f, 5.91f, 18.88f, 6.3f)
      close()
    }
  }

  val Overlay: ImageVector by lazy {
    icon("Overlay", PathFillType.EvenOdd) {
      moveTo(4f, 4f)
      horizontalLineTo(20f)
      curveTo(21.1f, 4f, 22f, 4.9f, 22f, 6f)
      verticalLineTo(18f)
      curveTo(22f, 19.1f, 21.1f, 20f, 20f, 20f)
      horizontalLineTo(4f)
      curveTo(2.9f, 20f, 2f, 19.1f, 2f, 18f)
      verticalLineTo(6f)
      curveTo(2f, 4.9f, 2.9f, 4f, 4f, 4f)
      close()
      moveTo(4f, 6f)
      verticalLineTo(18f)
      horizontalLineTo(20f)
      verticalLineTo(6f)
      close()
      moveTo(7.5f, 8f)
      horizontalLineTo(14.5f)
      curveTo(15.33f, 8f, 16f, 8.67f, 16f, 9.5f)
      verticalLineTo(11f)
      curveTo(16f, 11.83f, 15.33f, 12.5f, 14.5f, 12.5f)
      horizontalLineTo(7.5f)
      curveTo(6.67f, 12.5f, 6f, 11.83f, 6f, 11f)
      verticalLineTo(9.5f)
      curveTo(6f, 8.67f, 6.67f, 8f, 7.5f, 8f)
      close()
    }
  }

  val Tune: ImageVector by lazy {
    icon("Tune") {
      moveTo(3f, 17f)
      verticalLineTo(19f)
      horizontalLineTo(9f)
      verticalLineTo(17f)
      close()
      moveTo(3f, 5f)
      verticalLineTo(7f)
      horizontalLineTo(13f)
      verticalLineTo(5f)
      close()
      moveTo(13f, 21f)
      verticalLineTo(19f)
      horizontalLineTo(21f)
      verticalLineTo(17f)
      horizontalLineTo(13f)
      verticalLineTo(15f)
      horizontalLineTo(11f)
      verticalLineTo(21f)
      close()
      moveTo(7f, 9f)
      verticalLineTo(11f)
      horizontalLineTo(3f)
      verticalLineTo(13f)
      horizontalLineTo(7f)
      verticalLineTo(15f)
      horizontalLineTo(9f)
      verticalLineTo(9f)
      close()
      moveTo(21f, 13f)
      verticalLineTo(11f)
      horizontalLineTo(11f)
      verticalLineTo(13f)
      close()
      moveTo(15f, 9f)
      horizontalLineTo(17f)
      verticalLineTo(7f)
      horizontalLineTo(21f)
      verticalLineTo(5f)
      horizontalLineTo(17f)
      verticalLineTo(3f)
      horizontalLineTo(15f)
      close()
    }
  }

  val Bolt: ImageVector by lazy {
    icon("Bolt") {
      moveTo(11f, 21f)
      horizontalLineTo(10f)
      lineTo(11f, 14f)
      horizontalLineTo(7.5f)
      curveTo(6.62f, 14f, 6.13f, 12.97f, 6.67f, 12.28f)
      lineTo(13f, 3f)
      horizontalLineTo(14f)
      lineTo(13f, 10f)
      horizontalLineTo(16.5f)
      curveTo(17.38f, 10f, 17.87f, 11.03f, 17.33f, 11.72f)
      close()
    }
  }

  val Shield: ImageVector by lazy {
    icon("Shield") {
      moveTo(12f, 2f)
      lineTo(4f, 5f)
      verticalLineTo(11.09f)
      curveTo(4f, 16.14f, 7.41f, 20.85f, 12f, 22f)
      curveTo(16.59f, 20.85f, 20f, 16.14f, 20f, 11.09f)
      verticalLineTo(5f)
      close()
      moveTo(18f, 11.09f)
      curveTo(18f, 15.09f, 15.45f, 18.79f, 12f, 19.92f)
      curveTo(8.55f, 18.79f, 6f, 15.1f, 6f, 11.09f)
      verticalLineTo(6.39f)
      lineTo(12f, 4.14f)
      lineTo(18f, 6.39f)
      close()
    }
  }

  val Gamepad: ImageVector by lazy {
    icon("Gamepad", PathFillType.EvenOdd) {
      moveTo(6.5f, 7f)
      horizontalLineTo(17.5f)
      curveTo(19.99f, 7f, 22f, 9.01f, 22f, 11.5f)
      verticalLineTo(14.5f)
      curveTo(22f, 16.43f, 20.43f, 18f, 18.5f, 18f)
      curveTo(17.45f, 18f, 16.46f, 17.53f, 15.8f, 16.71f)
      lineTo(14.8f, 15.5f)
      horizontalLineTo(9.2f)
      lineTo(8.2f, 16.71f)
      curveTo(7.54f, 17.53f, 6.55f, 18f, 5.5f, 18f)
      curveTo(3.57f, 18f, 2f, 16.43f, 2f, 14.5f)
      verticalLineTo(11.5f)
      curveTo(2f, 9.01f, 4.01f, 7f, 6.5f, 7f)
      close()
      // D-pad cutout
      moveTo(7f, 10f)
      verticalLineTo(11.5f)
      horizontalLineTo(5.5f)
      verticalLineTo(13f)
      horizontalLineTo(7f)
      verticalLineTo(14.5f)
      horizontalLineTo(8.5f)
      verticalLineTo(13f)
      horizontalLineTo(10f)
      verticalLineTo(11.5f)
      horizontalLineTo(8.5f)
      verticalLineTo(10f)
      close()
      // Action dots cutout
      moveTo(16.5f, 10.25f)
      curveTo(15.81f, 10.25f, 15.25f, 10.81f, 15.25f, 11.5f)
      curveTo(15.25f, 12.19f, 15.81f, 12.75f, 16.5f, 12.75f)
      curveTo(17.19f, 12.75f, 17.75f, 12.19f, 17.75f, 11.5f)
      curveTo(17.75f, 10.81f, 17.19f, 10.25f, 16.5f, 10.25f)
      close()
      moveTo(14.5f, 12.25f)
      curveTo(13.81f, 12.25f, 13.25f, 12.81f, 13.25f, 13.5f)
      curveTo(13.25f, 14.19f, 13.81f, 14.75f, 14.5f, 14.75f)
      curveTo(15.19f, 14.75f, 15.75f, 14.19f, 15.75f, 13.5f)
      curveTo(15.75f, 12.81f, 15.19f, 12.25f, 14.5f, 12.25f)
      close()
    }
  }

  val QuickTile: ImageVector by lazy {
    icon("QuickTile") {
      moveTo(4f, 4f)
      horizontalLineTo(10f)
      curveTo(10.55f, 4f, 11f, 4.45f, 11f, 5f)
      verticalLineTo(10f)
      curveTo(11f, 10.55f, 10.55f, 11f, 10f, 11f)
      horizontalLineTo(4f)
      curveTo(3.45f, 11f, 3f, 10.55f, 3f, 10f)
      verticalLineTo(5f)
      curveTo(3f, 4.45f, 3.45f, 4f, 4f, 4f)
      close()
      moveTo(14f, 4f)
      horizontalLineTo(20f)
      curveTo(20.55f, 4f, 21f, 4.45f, 21f, 5f)
      verticalLineTo(10f)
      curveTo(21f, 10.55f, 20.55f, 11f, 20f, 11f)
      horizontalLineTo(14f)
      curveTo(13.45f, 11f, 13f, 10.55f, 13f, 10f)
      verticalLineTo(5f)
      curveTo(13f, 4.45f, 13.45f, 4f, 14f, 4f)
      close()
      moveTo(4f, 13f)
      horizontalLineTo(10f)
      curveTo(10.55f, 13f, 11f, 13.45f, 11f, 14f)
      verticalLineTo(19f)
      curveTo(11f, 19.55f, 10.55f, 20f, 10f, 20f)
      horizontalLineTo(4f)
      curveTo(3.45f, 20f, 3f, 19.55f, 3f, 19f)
      verticalLineTo(14f)
      curveTo(3f, 13.45f, 3.45f, 13f, 4f, 13f)
      close()
      moveTo(16f, 13f)
      horizontalLineTo(18f)
      verticalLineTo(15.5f)
      horizontalLineTo(20.5f)
      verticalLineTo(17.5f)
      horizontalLineTo(18f)
      verticalLineTo(20f)
      horizontalLineTo(16f)
      verticalLineTo(17.5f)
      horizontalLineTo(13.5f)
      verticalLineTo(15.5f)
      horizontalLineTo(16f)
      close()
    }
  }

  // --- Battery monitor ---
  val BatteryFilled: ImageVector by lazy {
    icon("BatteryFilled", PathFillType.EvenOdd) {
      moveTo(10f, 2f)
      horizontalLineTo(14f)
      curveTo(14.55f, 2f, 15f, 2.45f, 15f, 3f)
      verticalLineTo(4f)
      horizontalLineTo(9f)
      verticalLineTo(3f)
      curveTo(9f, 2.45f, 9.45f, 2f, 10f, 2f)
      close()
      moveTo(8f, 4f)
      horizontalLineTo(16f)
      curveTo(17.1f, 4f, 18f, 4.9f, 18f, 6f)
      verticalLineTo(20f)
      curveTo(18f, 21.1f, 17.1f, 22f, 16f, 22f)
      horizontalLineTo(8f)
      curveTo(6.9f, 22f, 6f, 21.1f, 6f, 20f)
      verticalLineTo(6f)
      curveTo(6f, 4.9f, 6.9f, 4f, 8f, 4f)
      close()
      moveTo(8.5f, 8f)
      horizontalLineTo(15.5f)
      verticalLineTo(10.5f)
      horizontalLineTo(8.5f)
      close()
    }
  }

  val BatteryOutlined: ImageVector by lazy {
    icon("BatteryOutlined", PathFillType.EvenOdd) {
      moveTo(10f, 2f)
      horizontalLineTo(14f)
      curveTo(14.55f, 2f, 15f, 2.45f, 15f, 3f)
      verticalLineTo(4f)
      horizontalLineTo(9f)
      verticalLineTo(3f)
      curveTo(9f, 2.45f, 9.45f, 2f, 10f, 2f)
      close()
      moveTo(8f, 4f)
      horizontalLineTo(16f)
      curveTo(17.1f, 4f, 18f, 4.9f, 18f, 6f)
      verticalLineTo(20f)
      curveTo(18f, 21.1f, 17.1f, 22f, 16f, 22f)
      horizontalLineTo(8f)
      curveTo(6.9f, 22f, 6f, 21.1f, 6f, 20f)
      verticalLineTo(6f)
      curveTo(6f, 4.9f, 6.9f, 4f, 8f, 4f)
      close()
      moveTo(8f, 6f)
      verticalLineTo(20f)
      horizontalLineTo(16f)
      verticalLineTo(6f)
      close()
      moveTo(9.5f, 13f)
      horizontalLineTo(14.5f)
      verticalLineTo(18.5f)
      horizontalLineTo(9.5f)
      close()
    }
  }

  val Export: ImageVector by lazy {
    icon("Export") {
      moveTo(12f, 3f)
      lineTo(7f, 8f)
      lineTo(8.4f, 9.4f)
      lineTo(11f, 6.8f)
      verticalLineTo(15f)
      horizontalLineTo(13f)
      verticalLineTo(6.8f)
      lineTo(15.6f, 9.4f)
      lineTo(17f, 8f)
      close()
      moveTo(5f, 13f)
      horizontalLineTo(7f)
      verticalLineTo(19f)
      horizontalLineTo(17f)
      verticalLineTo(13f)
      horizontalLineTo(19f)
      verticalLineTo(19f)
      curveTo(19f, 20.1f, 18.1f, 21f, 17f, 21f)
      horizontalLineTo(7f)
      curveTo(5.9f, 21f, 5f, 20.1f, 5f, 19f)
      close()
    }
  }

  val Copy: ImageVector by lazy {
    icon("Copy", PathFillType.EvenOdd) {
      moveTo(4f, 2f)
      horizontalLineTo(15f)
      verticalLineTo(4f)
      horizontalLineTo(4f)
      verticalLineTo(17f)
      horizontalLineTo(2f)
      verticalLineTo(4f)
      curveTo(2f, 2.9f, 2.9f, 2f, 4f, 2f)
      close()
      moveTo(8f, 6f)
      horizontalLineTo(19f)
      curveTo(20.1f, 6f, 21f, 6.9f, 21f, 8f)
      verticalLineTo(20f)
      curveTo(21f, 21.1f, 20.1f, 22f, 19f, 22f)
      horizontalLineTo(8f)
      curveTo(6.9f, 22f, 6f, 21.1f, 6f, 20f)
      verticalLineTo(8f)
      curveTo(6f, 6.9f, 6.9f, 6f, 8f, 6f)
      close()
      moveTo(8f, 8f)
      verticalLineTo(20f)
      horizontalLineTo(19f)
      verticalLineTo(8f)
      close()
    }
  }

  val Share: ImageVector by lazy {
    icon("Share") {
      moveTo(18f, 2f)
      curveTo(19.657f, 2f, 21f, 3.343f, 21f, 5f)
      curveTo(21f, 6.657f, 19.657f, 8f, 18f, 8f)
      curveTo(16.343f, 8f, 15f, 6.657f, 15f, 5f)
      curveTo(15f, 3.343f, 16.343f, 2f, 18f, 2f)
      close()
      moveTo(6f, 9f)
      curveTo(7.657f, 9f, 9f, 10.343f, 9f, 12f)
      curveTo(9f, 13.657f, 7.657f, 15f, 6f, 15f)
      curveTo(4.343f, 15f, 3f, 13.657f, 3f, 12f)
      curveTo(3f, 10.343f, 4.343f, 9f, 6f, 9f)
      close()
      moveTo(18f, 16f)
      curveTo(19.657f, 16f, 21f, 17.343f, 21f, 19f)
      curveTo(21f, 20.657f, 19.657f, 22f, 18f, 22f)
      curveTo(16.343f, 22f, 15f, 20.657f, 15f, 19f)
      curveTo(15f, 17.343f, 16.343f, 16f, 18f, 16f)
      close()
      moveTo(7.5f, 10.6f)
      lineTo(15.9f, 5.7f)
      lineTo(16.9f, 7.4f)
      lineTo(8.5f, 12.3f)
      close()
      moveTo(8.5f, 11.7f)
      lineTo(16.9f, 16.6f)
      lineTo(15.9f, 18.3f)
      lineTo(7.5f, 13.4f)
      close()
    }
  }

  val Moon: ImageVector by lazy {
    icon("Moon") {
      moveTo(12f, 3f)
      curveTo(7.03f, 3f, 3f, 7.03f, 3f, 12f)
      curveTo(3f, 16.97f, 7.03f, 21f, 12f, 21f)
      curveTo(16.97f, 21f, 21f, 16.97f, 21f, 12f)
      curveTo(21f, 11.54f, 20.96f, 11.08f, 20.9f, 10.64f)
      curveTo(19.92f, 12.01f, 18.32f, 12.9f, 16.5f, 12.9f)
      curveTo(13.52f, 12.9f, 11.1f, 10.48f, 11.1f, 7.5f)
      curveTo(11.1f, 5.69f, 11.99f, 4.08f, 13.36f, 3.1f)
      curveTo(12.92f, 3.04f, 12.46f, 3f, 12f, 3f)
      close()
    }
  }

  val Plug: ImageVector by lazy {
    icon("Plug") {
      moveTo(7f, 3f)
      horizontalLineTo(9f)
      verticalLineTo(7f)
      horizontalLineTo(15f)
      verticalLineTo(3f)
      horizontalLineTo(17f)
      verticalLineTo(7f)
      horizontalLineTo(18f)
      curveTo(18.55f, 7f, 19f, 7.45f, 19f, 8f)
      verticalLineTo(12f)
      curveTo(19f, 14.97f, 16.84f, 17.44f, 14f, 17.92f)
      verticalLineTo(21f)
      horizontalLineTo(10f)
      verticalLineTo(17.92f)
      curveTo(7.16f, 17.44f, 5f, 14.97f, 5f, 12f)
      verticalLineTo(8f)
      curveTo(5f, 7.45f, 5.45f, 7f, 6f, 7f)
      horizontalLineTo(7f)
      close()
    }
  }

  val Thermometer: ImageVector by lazy {
    icon("Thermometer", PathFillType.EvenOdd) {
      moveTo(15f, 13f)
      verticalLineTo(5f)
      curveTo(15f, 3.34f, 13.66f, 2f, 12f, 2f)
      curveTo(10.34f, 2f, 9f, 3.34f, 9f, 5f)
      verticalLineTo(13f)
      curveTo(7.79f, 13.91f, 7f, 15.37f, 7f, 17f)
      curveTo(7f, 19.76f, 9.24f, 22f, 12f, 22f)
      curveTo(14.76f, 22f, 17f, 19.76f, 17f, 17f)
      curveTo(17f, 15.37f, 16.21f, 13.91f, 15f, 13f)
      close()
      moveTo(11f, 5f)
      curveTo(11f, 4.45f, 11.45f, 4f, 12f, 4f)
      curveTo(12.55f, 4f, 13f, 4.45f, 13f, 5f)
      verticalLineTo(11f)
      horizontalLineTo(11f)
      close()
    }
  }

  val Warning: ImageVector by lazy {
    icon("Warning", PathFillType.EvenOdd) {
      moveTo(12f, 2.5f)
      curveTo(12.7f, 2.5f, 13.35f, 2.87f, 13.7f, 3.48f)
      lineTo(22f, 18f)
      curveTo(22.8f, 19.33f, 21.85f, 21f, 20.3f, 21f)
      horizontalLineTo(3.7f)
      curveTo(2.15f, 21f, 1.2f, 19.33f, 2f, 18f)
      lineTo(10.3f, 3.48f)
      curveTo(10.65f, 2.87f, 11.3f, 2.5f, 12f, 2.5f)
      close()
      moveTo(11f, 9f)
      verticalLineTo(14f)
      horizontalLineTo(13f)
      verticalLineTo(9f)
      close()
      moveTo(11f, 16f)
      verticalLineTo(18f)
      horizontalLineTo(13f)
      verticalLineTo(16f)
      close()
    }
  }

  val Database: ImageVector by lazy {
    icon("Database") {
      moveTo(12f, 2f)
      curveTo(7.58f, 2f, 4f, 3.57f, 4f, 5.5f)
      curveTo(4f, 7.43f, 7.58f, 9f, 12f, 9f)
      curveTo(16.42f, 9f, 20f, 7.43f, 20f, 5.5f)
      curveTo(20f, 3.57f, 16.42f, 2f, 12f, 2f)
      close()
      moveTo(4f, 8f)
      verticalLineTo(12f)
      curveTo(4f, 13.93f, 7.58f, 15.5f, 12f, 15.5f)
      curveTo(16.42f, 15.5f, 20f, 13.93f, 20f, 12f)
      verticalLineTo(8f)
      curveTo(20f, 9.93f, 16.42f, 11.2f, 12f, 11.2f)
      curveTo(7.58f, 11.2f, 4f, 9.93f, 4f, 8f)
      close()
      moveTo(4f, 14.5f)
      verticalLineTo(18.5f)
      curveTo(4f, 20.43f, 7.58f, 22f, 12f, 22f)
      curveTo(16.42f, 22f, 20f, 20.43f, 20f, 18.5f)
      verticalLineTo(14.5f)
      curveTo(20f, 16.43f, 16.42f, 17.7f, 12f, 17.7f)
      curveTo(7.58f, 17.7f, 4f, 16.43f, 4f, 14.5f)
      close()
    }
  }

  val Chip: ImageVector by lazy {
    icon("Chip", PathFillType.EvenOdd) {
      moveTo(9f, 2f)
      horizontalLineTo(11f)
      verticalLineTo(4f)
      horizontalLineTo(13f)
      verticalLineTo(2f)
      horizontalLineTo(15f)
      verticalLineTo(4f)
      horizontalLineTo(18f)
      curveTo(19.1f, 4f, 20f, 4.9f, 20f, 6f)
      verticalLineTo(9f)
      horizontalLineTo(22f)
      verticalLineTo(11f)
      horizontalLineTo(20f)
      verticalLineTo(13f)
      horizontalLineTo(22f)
      verticalLineTo(15f)
      horizontalLineTo(20f)
      verticalLineTo(18f)
      curveTo(20f, 19.1f, 19.1f, 20f, 18f, 20f)
      horizontalLineTo(15f)
      verticalLineTo(22f)
      horizontalLineTo(13f)
      verticalLineTo(20f)
      horizontalLineTo(11f)
      verticalLineTo(22f)
      horizontalLineTo(9f)
      verticalLineTo(20f)
      horizontalLineTo(6f)
      curveTo(4.9f, 20f, 4f, 19.1f, 4f, 18f)
      verticalLineTo(15f)
      horizontalLineTo(2f)
      verticalLineTo(13f)
      horizontalLineTo(4f)
      verticalLineTo(11f)
      horizontalLineTo(2f)
      verticalLineTo(9f)
      horizontalLineTo(4f)
      verticalLineTo(6f)
      curveTo(4f, 4.9f, 4.9f, 4f, 6f, 4f)
      horizontalLineTo(9f)
      close()
      moveTo(6f, 6f)
      verticalLineTo(18f)
      horizontalLineTo(18f)
      verticalLineTo(6f)
      close()
      moveTo(9f, 9f)
      horizontalLineTo(15f)
      verticalLineTo(15f)
      horizontalLineTo(9f)
      close()
    }
  }

  val Touch: ImageVector by lazy {
    icon("Touch") {
      moveTo(9f, 11.24f)
      verticalLineTo(7.5f)
      curveTo(9f, 6.12f, 10.12f, 5f, 11.5f, 5f)
      curveTo(12.88f, 5f, 14f, 6.12f, 14f, 7.5f)
      verticalLineTo(11.24f)
      curveTo(15.21f, 10.43f, 16f, 9.06f, 16f, 7.5f)
      curveTo(16f, 5.01f, 13.99f, 3f, 11.5f, 3f)
      curveTo(9.01f, 3f, 7f, 5.01f, 7f, 7.5f)
      curveTo(7f, 9.06f, 7.79f, 10.43f, 9f, 11.24f)
      close()
      moveTo(18.84f, 15.87f)
      lineTo(14.3f, 13.61f)
      curveTo(14.13f, 13.54f, 13.95f, 13.5f, 13.76f, 13.5f)
      horizontalLineTo(13f)
      verticalLineTo(7.5f)
      curveTo(13f, 6.67f, 12.33f, 6f, 11.5f, 6f)
      curveTo(10.67f, 6f, 10f, 6.67f, 10f, 7.5f)
      verticalLineTo(18.24f)
      lineTo(6.57f, 17.52f)
      curveTo(6.49f, 17.51f, 6.42f, 17.49f, 6.33f, 17.49f)
      curveTo(6.02f, 17.49f, 5.74f, 17.62f, 5.54f, 17.82f)
      lineTo(4.75f, 18.62f)
      lineTo(9.69f, 23.56f)
      curveTo(9.96f, 23.83f, 10.34f, 24f, 10.75f, 24f)
      horizontalLineTo(17.54f)
      curveTo(18.29f, 24f, 18.87f, 23.45f, 18.98f, 22.72f)
      lineTo(19.73f, 17.45f)
      curveTo(19.74f, 17.38f, 19.75f, 17.31f, 19.75f, 17.25f)
      curveTo(19.75f, 16.63f, 19.37f, 16.09f, 18.84f, 15.87f)
      close()
    }
  }

  val Heart: ImageVector by lazy {
    icon("Heart") {
      moveTo(12f, 21.35f)
      lineTo(10.55f, 20.03f)
      curveTo(5.4f, 15.36f, 2f, 12.28f, 2f, 8.5f)
      curveTo(2f, 5.42f, 4.42f, 3f, 7.5f, 3f)
      curveTo(9.24f, 3f, 10.91f, 3.81f, 12f, 5.09f)
      curveTo(13.09f, 3.81f, 14.76f, 3f, 16.5f, 3f)
      curveTo(19.58f, 3f, 22f, 5.42f, 22f, 8.5f)
      curveTo(22f, 12.28f, 18.6f, 15.36f, 13.45f, 20.04f)
      close()
    }
  }
}
