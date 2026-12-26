package com.doctorlestrange.turndevon.ui.components

import androidx.compose.animation.animateColor
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.doctorlestrange.turndevon.R
import com.doctorlestrange.turndevon.ui.DevModeUiState
import com.doctorlestrange.turndevon.ui.theme.EmeraldThumbIcon

private enum class ToggleVisualState {
    Loading,
    Restricted,
    Enabled,
    Disabled,
}

@Composable
fun HeroToggleCard(
    uiState: DevModeUiState,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLoaded = uiState.hasLoadedOnce
    val isEnabled = isLoaded && uiState.isDeveloperModeEnabled
    val isRestricted = isLoaded && uiState.isDisallowedByPolicy
    val canToggle = isLoaded && uiState.canToggleDirectly

    val visualState = when {
        !isLoaded -> ToggleVisualState.Loading
        isRestricted -> ToggleVisualState.Restricted
        isEnabled -> ToggleVisualState.Enabled
        else -> ToggleVisualState.Disabled
    }

    val transition = updateTransition(
        targetState = visualState,
        label = "hero_toggle_state",
    )

    val cardBorderColor by transition.animateColor(
        transitionSpec = { tween(durationMillis = 160) },
        label = "card_border",
    ) { state ->
        when (state) {
            ToggleVisualState.Restricted -> MaterialTheme.colorScheme.error.copy(alpha = 0.38f)
            ToggleVisualState.Enabled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
            ToggleVisualState.Loading, ToggleVisualState.Disabled -> MaterialTheme.colorScheme.outlineVariant
        }
    }

    val statusColor by transition.animateColor(
        transitionSpec = { tween(durationMillis = 160) },
        label = "status_color",
    ) { state ->
        when (state) {
            ToggleVisualState.Restricted -> MaterialTheme.colorScheme.error
            ToggleVisualState.Enabled -> MaterialTheme.colorScheme.primary
            ToggleVisualState.Loading, ToggleVisualState.Disabled -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    }

    val cardColor by transition.animateColor(
        transitionSpec = { tween(durationMillis = 180) },
        label = "card_color",
    ) { state ->
        when (state) {
            ToggleVisualState.Restricted -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.16f)
            ToggleVisualState.Enabled -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
            ToggleVisualState.Loading, ToggleVisualState.Disabled -> MaterialTheme.colorScheme.surface
        }
    }

    val nudgeOffsetPx = remember { Animatable(0f) }
    val density = LocalDensity.current
    LaunchedEffect(uiState.nudgeCounter) {
        if (uiState.nudgeCounter > 0) {
            val stepPx = with(density) { 6.dp.toPx() }
            nudgeOffsetPx.snapTo(0f)
            nudgeOffsetPx.animateTo(-stepPx, tween(42))
            nudgeOffsetPx.animateTo(stepPx, tween(48))
            nudgeOffsetPx.animateTo(-stepPx * 0.5f, tween(42))
            nudgeOffsetPx.animateTo(0f, tween(42))
        }
    }

    val statusLabel = when (visualState) {
        ToggleVisualState.Loading -> stringResource(R.string.status_checking)
        ToggleVisualState.Restricted -> stringResource(R.string.status_restricted)
        ToggleVisualState.Enabled -> stringResource(R.string.status_enabled)
        ToggleVisualState.Disabled -> stringResource(R.string.status_disabled)
    }

    val subtitleText = when {
        !isLoaded -> stringResource(R.string.subtitle_checking)
        uiState.showBusyIndicator -> stringResource(R.string.subtitle_updating)
        isRestricted -> stringResource(R.string.subtitle_restricted)
        !uiState.hasWriteSecureSettings -> stringResource(R.string.subtitle_permission_needed)
        isEnabled -> stringResource(R.string.subtitle_enabled)
        else -> stringResource(R.string.subtitle_disabled)
    }

    val toggleContentDescription = when {
        !isLoaded -> stringResource(R.string.toggle_cd_checking)
        isRestricted -> stringResource(R.string.toggle_cd_restricted)
        !canToggle -> stringResource(R.string.toggle_cd_needs_access)
        isEnabled -> stringResource(R.string.toggle_cd_enabled)
        else -> stringResource(R.string.toggle_cd_disabled)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { translationX = nudgeOffsetPx.value },
        shape = RoundedCornerShape(30.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, cardBorderColor),
    ) {
        Column(
            modifier = Modifier
                .background(cardColor)
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor),
                )
                Text(
                    text = stringResource(R.string.hero_label).uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(28.dp))

            PrecisionToggleSwitch(
                isLoaded = isLoaded,
                checked = isEnabled,
                canToggle = canToggle,
                isRestricted = isRestricted,
                showBusyIndicator = uiState.showBusyIndicator,
                interactionEnabled = isLoaded && !uiState.isUpdating,
                contentDescription = toggleContentDescription,
                stateDescription = statusLabel,
                onClick = onToggle,
            )

            Spacer(modifier = Modifier.height(28.dp))

            Text(
                text = statusLabel,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = if (isEnabled || isRestricted) statusColor else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PrecisionToggleSwitch(
    isLoaded: Boolean,
    checked: Boolean,
    canToggle: Boolean,
    isRestricted: Boolean,
    showBusyIndicator: Boolean,
    interactionEnabled: Boolean,
    contentDescription: String,
    stateDescription: String,
    onClick: () -> Unit,
) {
    val trackWidth = 112.dp
    val trackHeight = 60.dp
    val thumbSize = 48.dp
    val thumbPadding = 6.dp
    val maxTravelPx = with(LocalDensity.current) {
        (trackWidth - thumbSize - (thumbPadding * 2)).toPx()
    }
    val directionSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f

    val switchTransition = updateTransition(
        targetState = checked,
        label = "switch_motion",
    )

    val thumbFraction by switchTransition.animateFloat(
        transitionSpec = {
            spring(
                dampingRatio = 0.78f,
                stiffness = Spring.StiffnessMedium,
            )
        },
        label = "thumb_fraction",
    ) { isChecked ->
        if (isChecked) 1f else 0f
    }

    val haloAlpha by switchTransition.animateFloat(
        transitionSpec = { tween(durationMillis = 160) },
        label = "halo_alpha",
    ) { isChecked ->
        if (isChecked) 0.16f else 0f
    }

    val trackColor = when {
        !isLoaded -> MaterialTheme.colorScheme.surfaceContainerHigh
        isRestricted -> MaterialTheme.colorScheme.errorContainer
        checked -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

    val trackBorderColor = when {
        !isLoaded -> MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        isRestricted -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
        checked -> MaterialTheme.colorScheme.primary
        !canToggle -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    }

    val thumbColor = if (checked && !isRestricted) Color.White else MaterialTheme.colorScheme.surface
    val thumbBorderColor = if (checked && !isRestricted) {
        Color.Transparent
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    val thumbIconColor = when {
        !isLoaded -> MaterialTheme.colorScheme.onSurfaceVariant
        isRestricted -> MaterialTheme.colorScheme.error
        checked -> EmeraldThumbIcon
        !canToggle -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val interactionSource = remember { MutableInteractionSource() }
    val rippleIndication = ripple(
        bounded = true,
        color = if (checked) Color.White.copy(alpha = 0.28f) else Color.Unspecified,
    )

    val interactionModifier = if (canToggle) {
        Modifier.toggleable(
            value = checked,
            interactionSource = interactionSource,
            indication = rippleIndication,
            enabled = interactionEnabled,
            role = Role.Switch,
            onValueChange = { onClick() },
        )
    } else {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = rippleIndication,
            enabled = interactionEnabled,
            role = Role.Button,
            onClick = onClick,
        )
    }

    val haloColor = MaterialTheme.colorScheme.primary

    Box(contentAlignment = Alignment.Center) {
        // GPU-only alpha halo (zero shader reallocation, zero relayout).
        Box(
            modifier = Modifier
                .width(trackWidth + 20.dp)
                .height(trackHeight + 20.dp)
                .graphicsLayer { alpha = haloAlpha }
                .clip(RoundedCornerShape(50))
                .background(haloColor),
        )

        Box(
            modifier = Modifier
                .testTag("dev_mode_toggle")
                .width(trackWidth)
                .height(trackHeight)
                .clip(RoundedCornerShape(50))
                .background(trackColor)
                .border(
                    width = 1.5.dp,
                    color = trackBorderColor,
                    shape = RoundedCornerShape(50),
                )
                .semantics {
                    this.contentDescription = contentDescription
                    this.stateDescription = stateDescription
                }
                .then(interactionModifier)
                .padding(thumbPadding),
            contentAlignment = Alignment.CenterStart,
        ) {
            // Pure GPU translationX skips recomposition and layout during spring travel.
            Box(
                modifier = Modifier
                    .graphicsLayer { translationX = directionSign * thumbFraction * maxTravelPx }
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(thumbColor)
                    .border(width = 1.dp, color = thumbBorderColor, shape = CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    !isLoaded || showBusyIndicator -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp,
                            color = thumbIconColor,
                        )
                    }

                    !canToggle -> {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = thumbIconColor,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    checked -> {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = null,
                            tint = thumbIconColor,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    else -> {
                        Icon(
                            imageVector = Icons.Rounded.PowerSettingsNew,
                            contentDescription = null,
                            tint = thumbIconColor,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}
