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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.smrp.launcher.ui.theme.AccentOrange
import com.smrp.launcher.ui.theme.CardBorder
import com.smrp.launcher.ui.theme.CardSurface
import com.smrp.launcher.ui.theme.CardSurfaceElevated
import com.smrp.launcher.ui.theme.OfflineRed
import com.smrp.launcher.ui.theme.OnlineGreen
import com.smrp.launcher.ui.theme.TextMuted
import com.smrp.launcher.ui.theme.TextPrimary
import com.smrp.launcher.ui.theme.TextSecondary

@Composable
fun NicknameCard(
    nickname: String,
    isValid: Boolean,
    onNicknameChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val showValidationError = nickname.isNotEmpty() && !isValid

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
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "PLAYER IDENTITY",
                style = MaterialTheme.typography.labelMedium,
                color = AccentOrange
            )
            if (isValid) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Valid nickname",
                        tint = OnlineGreen,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Valid",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnlineGreen
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = nickname,
            onValueChange = onNicknameChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Nickname (Firstname_Lastname)") },
            placeholder = { Text("e.g. John_Doe") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = null,
                    tint = if (showValidationError) OfflineRed else TextSecondary
                )
            },
            trailingIcon = {
                if (showValidationError) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = "Invalid nickname",
                        tint = OfflineRed
                    )
                }
            },
            isError = showValidationError,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Done
            ),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = CardSurfaceElevated,
                unfocusedContainerColor = CardSurfaceElevated,
                errorContainerColor = CardSurfaceElevated,
                focusedBorderColor = AccentOrange,
                unfocusedBorderColor = CardBorder,
                errorBorderColor = OfflineRed,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
                focusedLabelColor = AccentOrange,
                unfocusedLabelColor = TextSecondary,
                cursorColor = AccentOrange
            )
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = if (showValidationError) {
                "Must be 3-24 characters using A-Z, 0-9, _, [, ], ( )"
            } else {
                "Written to SAMP/settings.ini before launching"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (showValidationError) OfflineRed else TextMuted
        )
    }
}
