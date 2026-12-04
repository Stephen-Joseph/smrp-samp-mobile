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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.smrp.launcher.config.AppConstants
import com.smrp.launcher.ui.LaunchAlert
import com.smrp.launcher.ui.theme.AccentBlue
import com.smrp.launcher.ui.theme.AccentOrange
import com.smrp.launcher.ui.theme.CardBorder
import com.smrp.launcher.ui.theme.CardSurface
import com.smrp.launcher.ui.theme.CardSurfaceElevated
import com.smrp.launcher.ui.theme.CheckingAmber
import com.smrp.launcher.ui.theme.TextMuted
import com.smrp.launcher.ui.theme.TextPrimary
import com.smrp.launcher.ui.theme.TextSecondary

@Composable
fun SettingsDialog(
    cacheDirectoryPath: String,
    isBusy: Boolean,
    onVerifyFiles: () -> Unit,
    onRedownloadFiles: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = {
            Text(
                text = "Launcher Settings",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InfoBox(
                    label = "LOCKED ENDPOINT",
                    value = "${AppConstants.SERVER_NAME} (${AppConstants.SERVER_IP}:${AppConstants.SERVER_PORT})"
                )
                InfoBox(
                    label = "LAUNCH MODE",
                    value = if (AppConstants.USE_EMBEDDED_NATIVE) {
                        "Embedded Native (SAMP + libGTASA)"
                    } else {
                        "External Package (${AppConstants.TARGET_CLIENT_PACKAGE})"
                    }
                )
                InfoBox(
                    label = "STORAGE DIRECTORY",
                    value = cacheDirectoryPath.ifBlank { "Unavailable" }
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Verify / Re-download Files",
                    style = MaterialTheme.typography.labelMedium,
                    color = AccentOrange
                )

                OutlinedButton(
                    onClick = {
                        onVerifyFiles()
                        onDismiss()
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Verified,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("Verify Local Files", color = TextPrimary)
                }

                Button(
                    onClick = {
                        onRedownloadFiles()
                        onDismiss()
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentOrange)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("Re-download Game Files", color = TextPrimary)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = TextSecondary)
            }
        }
    )
}

@Composable
fun LaunchAlertDialog(
    alert: LaunchAlert,
    onDismiss: () -> Unit
) {
    val (title, body) = when (alert) {
        is LaunchAlert.ExternalClientNotInstalled -> {
            "SA-MP Client Not Installed" to
                "SAMP/settings.ini was updated for ${AppConstants.SERVER_IP}:${AppConstants.SERVER_PORT}, " +
                "but no installed client matched package:\n\n${alert.packageName}\n\n" +
                "Install the target SA-MP Mobile APK or set USE_EMBEDDED_NATIVE = true with native .so libraries in jniLibs."
        }
        is LaunchAlert.Error -> {
            "Launch Error" to alert.message
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        icon = {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = CheckingAmber,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = title,
                color = TextPrimary,
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Text(
                text = body,
                color = TextSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = AccentOrange)
            ) {
                Text("OK", color = TextPrimary)
            }
        }
    )
}

@Composable
private fun InfoBox(label: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CardSurfaceElevated)
            .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = TextPrimary
        )
    }
}
