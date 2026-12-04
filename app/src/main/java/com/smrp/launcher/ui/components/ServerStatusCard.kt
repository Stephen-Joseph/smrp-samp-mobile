package com.smrp.launcher.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smrp.launcher.config.AppConstants
import com.smrp.launcher.data.ServerStatus
import com.smrp.launcher.ui.theme.AccentBlue
import com.smrp.launcher.ui.theme.AccentOrange
import com.smrp.launcher.ui.theme.CardBorder
import com.smrp.launcher.ui.theme.CardSurface
import com.smrp.launcher.ui.theme.CardSurfaceElevated
import com.smrp.launcher.ui.theme.CheckingAmber
import com.smrp.launcher.ui.theme.CheckingAmberBg
import com.smrp.launcher.ui.theme.OfflineRed
import com.smrp.launcher.ui.theme.OfflineRedBg
import com.smrp.launcher.ui.theme.OnlineGreen
import com.smrp.launcher.ui.theme.OnlineGreenBg
import com.smrp.launcher.ui.theme.TextMuted
import com.smrp.launcher.ui.theme.TextPrimary
import com.smrp.launcher.ui.theme.TextSecondary

@Composable
fun ServerStatusCard(
    status: ServerStatus,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
            .padding(18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "LOCKED SERVER",
                    style = MaterialTheme.typography.labelMedium,
                    color = AccentOrange
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = AppConstants.SERVER_NAME,
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusBadge(status = status)
                IconButton(
                    onClick = onRefresh,
                    enabled = !status.isChecking,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(CardSurfaceElevated)
                        .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                ) {
                    if (status.isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = AccentBlue
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh server status",
                            tint = TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Locked read-only endpoint display
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(CardSurfaceElevated)
                .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = "Locked IP",
                tint = TextMuted,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "${AppConstants.SERVER_IP}:${AppConstants.SERVER_PORT}",
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            if (!status.hostNameFromServer.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "• ${status.hostNameFromServer}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricTile(
                icon = Icons.Rounded.People,
                label = "PLAYERS",
                value = if (status.isOnline) "${status.players} / ${status.maxPlayers}" else "-- / --",
                tint = if (status.isOnline) AccentBlue else TextMuted,
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                icon = Icons.Rounded.Speed,
                label = "PING",
                value = if (status.isOnline && status.pingMs != null) "${status.pingMs} ms" else "-- ms",
                tint = when {
                    !status.isOnline || status.pingMs == null -> TextMuted
                    status.pingMs <= 90 -> OnlineGreen
                    status.pingMs <= 180 -> CheckingAmber
                    else -> OfflineRed
                },
                modifier = Modifier.weight(1f)
            )
        }

        if (!status.gameMode.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Mode: ${status.gameMode}" +
                    (status.language?.let { "  •  $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else if (!status.isOnline && !status.isChecking && !status.errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = status.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StatusBadge(status: ServerStatus) {
    val (label, dotColor, bgColor) = when {
        status.isChecking -> Triple("CHECKING", CheckingAmber, CheckingAmberBg)
        status.isOnline -> Triple("ONLINE", OnlineGreen, OnlineGreenBg)
        else -> Triple("OFFLINE", OfflineRed, OfflineRedBg)
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .border(1.dp, dotColor.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = dotColor
        )
    }
}

@Composable
private fun MetricTile(
    icon: ImageVector,
    label: String,
    value: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CardSurfaceElevated)
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
        }
    }
}
