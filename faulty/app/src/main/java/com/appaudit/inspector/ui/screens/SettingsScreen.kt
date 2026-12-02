    q1₹package com.appaudit.inspector.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.appaudit.inspector.model.AuditConfig
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    config: AuditConfig,
    onSaveConfig: (AuditConfig) -> Unit
) {
    var maxScreens by remember(config) { mutableFloatStateOf(config.maxScreens.toFloat()) }
    var maxActions by remember(config) { mutableFloatStateOf(config.maxActionsPerScreen.toFloat()) }
    var delayMs by remember(config) { mutableFloatStateOf(config.actionDelayMs.toFloat()) }
    var safeMode by remember(config) { mutableStateOf(config.safeModeSkipDestructive) }
    var enableAi by remember(config) { mutableStateOf(config.enableAiVisionAudit) }
    var apiKey by remember(config) { mutableStateOf(config.geminiApiKey) }
    var savedBanner by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = "Crawler & Audit Settings",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(12.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Max Screens to Crawl: ${maxScreens.roundToInt()}", fontWeight = FontWeight.Medium)
                Slider(
                    value = maxScreens,
                    onValueChange = { maxScreens = it; savedBanner = false },
                    valueRange = 5f..60f
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text("Max Taps per Screen: ${maxActions.roundToInt()}", fontWeight = FontWeight.Medium)
                Slider(
                    value = maxActions,
                    onValueChange = { maxActions = it; savedBanner = false },
                    valueRange = 2f..15f
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text("Wait After Each Tap: ${delayMs.roundToInt()} ms", fontWeight = FontWeight.Medium)
                Slider(
                    value = delayMs,
                    onValueChange = { delayMs = it; savedBanner = false },
                    valueRange = 800f..3000f
                )

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Safe Mode (Skip Destructive Actions)", fontWeight = FontWeight.Medium)
                        Text(
                            text = "Skips buttons labeled Delete, Logout, Pay, Purchase, Checkout, or Uninstall.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                    }
                    Switch(
                        checked = safeMode,
                        onCheckedChange = { safeMode = it; savedBanner = false }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Optional AI Visual UX Review", fontWeight = FontWeight.Medium)
                        Text(
                            text = "Uses Gemini Vision on captured screenshots to spot visual polish, contrast, and product UX improvements.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                    }
                    Switch(
                        checked = enableAi,
                        onCheckedChange = { enableAi = it; savedBanner = false }
                    )
                }

                if (enableAi) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it; savedBanner = false },
                        label = { Text("Gemini API Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Button(
            onClick = {
                onSaveConfig(
                    AuditConfig(
                        maxScreens = maxScreens.roundToInt(),
                        maxActionsPerScreen = maxActions.roundToInt(),
                        actionDelayMs = delayMs.roundToInt().toLong(),
                        safeModeSkipDestructive = safeMode,
                        enableAiVisionAudit = enableAi,
                        geminiApiKey = apiKey.trim()
                    )
                )
                savedBanner = true
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (savedBanner) "Settings Saved" else "Save Settings")
        }

        Spacer(modifier = Modifier.height(16.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Android 13+ Sideload Tip", fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "If Android blocks turning on the Accessibility Service after installing the APK manually, open Phone Settings -> Apps -> AppAudit Inspector -> tap the 3-dot menu (top right) -> Allow restricted settings.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
