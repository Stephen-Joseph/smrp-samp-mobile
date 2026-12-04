package com.smrp.launcher.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smrp.launcher.data.CachePhase
import com.smrp.launcher.data.CacheState
import com.smrp.launcher.ui.theme.AccentBlue
import com.smrp.launcher.ui.theme.AccentOrange
import com.smrp.launcher.ui.theme.CardBorder
import com.smrp.launcher.ui.theme.CardSurface
import com.smrp.launcher.ui.theme.CardSurfaceElevated
import com.smrp.launcher.ui.theme.CheckingAmber
import com.smrp.launcher.ui.theme.OfflineRed
import com.smrp.launcher.ui.theme.OnlineGreen
import com.smrp.launcher.ui.theme.TextMuted
import com.smrp.launcher.ui.theme.TextPrimary
import com.smrp.launcher.ui.theme.TextSecondary

@Composable
fun CacheProgressCard(
    cacheState: CacheState,
    onPauseDownload: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (statusIcon, statusTint) = when (cacheState.phase) {
        CachePhase.READY -> Icons.Rounded.CheckCircle to OnlineGreen
        CachePhase.ERROR -> Icons.Rounded.ErrorOutline to OfflineRed
        CachePhase.EXTRACTING -> Icons.Rounded.FolderZip to CheckingAmber
        CachePhase.PAUSED -> Icons.Rounded.PauseCircleOutline to CheckingAmber
        else -> Icons.Rounded.CloudDownload to AccentBlue
    }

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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = statusIcon,
                    contentDescription = null,
                    tint = statusTint,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = "GAME CACHE",
                        style = MaterialTheme.typography.labelMedium,
                        color = AccentOrange
                    )
                    Text(
                        text = cacheState.statusText,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                }
            }

            if (cacheState.phase == CachePhase.DOWNLOADING) {
                TextButton(onClick = onPauseDownload) {
                    Text(
                        text = "Pause",
                        color = CheckingAmber,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            } else if (!cacheState.isIndeterminate) {
                Text(
                    text = "${cacheState.percentage}%",
                    style = MaterialTheme.typography.titleMedium,
                    color = statusTint
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (cacheState.isIndeterminate && cacheState.isBusy) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = statusTint,
                trackColor = CardSurfaceElevated,
                strokeCap = StrokeCap.Round
            )
        } else {
            LinearProgressIndicator(
                progress = { cacheState.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = statusTint,
                trackColor = CardSurfaceElevated,
                strokeCap = StrokeCap.Round
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val sizeText = when {
                cacheState.formattedSizeProgress.isNotEmpty() -> {
                    if (cacheState.formattedSpeed.isNotEmpty()) {
                        "${cacheState.formattedSizeProgress}  •  ${cacheState.formattedSpeed}"
                    } else {
                        cacheState.formattedSizeProgress
                    }
                }
                cacheState.isReady -> "Verified in app external files"
                cacheState.phase == CachePhase.MISSING -> "Download required before playing"
                else -> ""
            }

            Text(
                text = sizeText,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            if (cacheState.phase == CachePhase.DOWNLOADING ||
                cacheState.phase == CachePhase.EXTRACTING ||
                cacheState.phase == CachePhase.PAUSED
            ) {
                if (!cacheState.isIndeterminate) {
                    Text(
                        text = "${cacheState.percentage}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }

        if (cacheState.phase == CachePhase.DOWNLOADING || cacheState.phase == CachePhase.EXTRACTING) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Screen stays awake • Continues in background if minimized",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        }

        if (!cacheState.errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = cacheState.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = OfflineRed
            )
        }

        if (cacheState.cacheDirectoryPath.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = cacheState.cacheDirectoryPath,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
