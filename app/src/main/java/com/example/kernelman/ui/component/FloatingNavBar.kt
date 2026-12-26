package com.example.kernelman.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class TopLevelTab(
  val label: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
) {
  HOME("Home", KernelIcons.HomeFilled, KernelIcons.HomeOutlined),
  BATTERY("Battery", KernelIcons.BatteryFilled, KernelIcons.BatteryOutlined),
  MONITOR("Monitor", KernelIcons.MonitorFilled, KernelIcons.MonitorOutlined),
  BYPASS("Bypass", KernelIcons.BypassFilled, KernelIcons.BypassOutlined),
}

@Composable
fun FloatingNavBar(
  selectedTab: TopLevelTab,
  onSelectTab: (TopLevelTab) -> Unit,
  modifier: Modifier = Modifier,
  batteryActiveDot: Boolean = false,
  monitorActiveDot: Boolean = false,
  bypassActiveDot: Boolean = false,
  showAddFab: Boolean = false,
  addFabEnabled: Boolean = true,
  onAddClick: () -> Unit = {},
) {
  val dockHeight = 64.dp
  val fabGap = 10.dp
  val fabSlotWidthState =
    animateDpAsState(
      targetValue = if (showAddFab) fabGap + dockHeight else 0.dp,
      animationSpec =
        if (showAddFab) {
          spring(dampingRatio = 0.8f, stiffness = 380f)
        } else {
          spring(dampingRatio = 0.85f, stiffness = 420f)
        },
      label = "fabSlotWidth",
    )
  val fabScaleState =
    animateFloatAsState(
      targetValue = if (showAddFab) 1f else 0.7f,
      animationSpec =
        if (showAddFab) {
          spring(dampingRatio = 0.75f, stiffness = 420f)
        } else {
          spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 800f)
        },
      label = "fabScale",
    )
  val fabAlphaState =
    animateFloatAsState(
      targetValue = if (showAddFab) 1f else 0f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f),
      label = "fabAlpha",
    )
  val keepFabInTree by
    remember(showAddFab) {
      derivedStateOf {
        showAddFab || fabSlotWidthState.value > 0.5.dp || fabAlphaState.value > 0.005f
      }
    }

  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 12.dp, vertical = 14.dp),
    contentAlignment = Alignment.Center,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      Surface(
        modifier =
          Modifier
            .weight(1f, fill = false)
            // With the FAB showing on a 360dp screen the dock gets 262dp, which overrides this minimum.
            .widthIn(min = 276.dp, max = 336.dp)
            .height(dockHeight),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
        tonalElevation = 4.dp,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(6.dp),
          horizontalArrangement = Arrangement.spacedBy(2.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TopLevelTab.entries.forEach { tab ->
            val isSelected = tab == selectedTab
            val showDot =
              (tab == TopLevelTab.BATTERY && batteryActiveDot) ||
                (tab == TopLevelTab.MONITOR && monitorActiveDot) ||
                (tab == TopLevelTab.BYPASS && bypassActiveDot)
            FloatingNavBarItem(
              tab = tab,
              selected = isSelected,
              showActiveDot = showDot,
              onClick = { onSelectTab(tab) },
              modifier = Modifier.weight(1f),
            )
          }
        }
      }

      if (keepFabInTree) {
        Box(
          modifier =
            Modifier.layout { measurable, _ ->
              val fabPx = dockHeight.roundToPx()
              val gapPx = fabGap.roundToPx()
              val widthPx = fabSlotWidthState.value.roundToPx().coerceAtLeast(0)
              val placeable = measurable.measure(Constraints.fixed(fabPx, fabPx))
              layout(width = widthPx, height = fabPx) {
                if (fabAlphaState.value > 0.005f) {
                  placeable.place(x = gapPx, y = 0)
                }
              }
            },
        ) {
          Surface(
            onClick = onAddClick,
            enabled = addFabEnabled && showAddFab,
            modifier =
              Modifier
                .size(dockHeight)
                .graphicsLayer {
                  val currentScale = fabScaleState.value
                  val currentAlpha = fabAlphaState.value
                  scaleX = currentScale
                  scaleY = currentScale
                  alpha = currentAlpha
                  shadowElevation = 8.dp.toPx() * currentAlpha
                  shape = CircleShape
                  clip = false
                },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shadowElevation = 0.dp,
            tonalElevation = 4.dp,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
          ) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                imageVector = KernelIcons.Add,
                contentDescription = "New profile",
                modifier = Modifier.size(26.dp),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun FloatingNavBarItem(
  tab: TopLevelTab,
  selected: Boolean,
  showActiveDot: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val pillColor by
    animateColorAsState(
      targetValue = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
      animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f),
      label = "navPillColor",
    )
  val contentColor by
    animateColorAsState(
      targetValue =
        if (selected) {
          MaterialTheme.colorScheme.onSecondaryContainer
        } else {
          MaterialTheme.colorScheme.onSurfaceVariant
        },
      animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f),
      label = "navContentColor",
    )
  val horizontalPad by
    animateDpAsState(
      targetValue = if (selected) 4.dp else 2.dp,
      animationSpec = spring(dampingRatio = 0.8f, stiffness = 380f),
      label = "navPad",
    )
  val interactionSource = remember { MutableInteractionSource() }

  Box(
    modifier =
      modifier
        .height(52.dp)
        .clip(CircleShape)
        .background(pillColor)
        .semantics { this.selected = selected }
        .clickable(
          interactionSource = interactionSource,
          indication = ripple(bounded = true),
          role = Role.Tab,
          onClick = onClick,
        ).padding(horizontal = horizontalPad),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Box(contentAlignment = Alignment.TopEnd) {
        Icon(
          imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
          contentDescription = null,
          tint = contentColor,
          modifier = Modifier.size(22.dp),
        )
        if (showActiveDot) {
          Box(
            modifier =
              Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
          )
        }
      }
      Text(
        text = tab.label,
        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.1.sp),
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        color = contentColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
