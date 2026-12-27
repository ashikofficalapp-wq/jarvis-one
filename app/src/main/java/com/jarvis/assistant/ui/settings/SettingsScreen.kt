package com.jarvis.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.jarvis.assistant.service.JarvisAccessibilityService
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.live.FenrirPreview
import com.jarvis.assistant.ui.theme.JarvisTypography
import com.jarvis.assistant.ui.theme.LocalJarvisPalette

/**
 * Full-screen left-aligned monochrome settings with exactly 5 rows separated by 1 px hairlines.
 */
@Composable
fun SettingsScreen(
    maskedApiKey: String,
    selectedVoice: String,
    currentAssistant: String = "Jarvis",
    wakeWordEnabled: Boolean,
    isDarkTheme: Boolean,
    onBack: () -> Unit,
    onOpenApiKey: () -> Unit,
    onOpenVoicePicker: () -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onToggleTheme: (Boolean) -> Unit,
    onOpenPhoneControlExplainer: () -> Unit,
    onOpenVoiceFeatures: () -> Unit = {}
) {
    val palette = LocalJarvisPalette.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var accessibilityOn by remember {
        mutableStateOf(JarvisAccessibilityService.isEnabled(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityOn = JarvisAccessibilityService.isEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "settings", backLabel = "done", onBack = onBack)

        Spacer(modifier = Modifier.height(24.dp))

        HairlineDivider()

        // Row 1 - api key
        SettingsActionRow(
            label = "api key",
            value = maskedApiKey,
            onClick = onOpenApiKey
        )
        HairlineDivider()

        // Row 2 - voice
        SettingsActionRow(
            label = "voice",
            value = selectedVoice.lowercase(),
            onClick = onOpenVoicePicker
        )
        HairlineDivider()

        // Current assistant (switch on the home screen selector).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 15.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "assistant",
                style = JarvisTypography.bodyLight,
                color = palette.primary
            )
            Text(
                text = currentAssistant.lowercase(),
                style = JarvisTypography.bodyLight,
                color = palette.secondary
            )
        }
        HairlineDivider()

        // Row 3 - wake word
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onToggleWakeWord(!wakeWordEnabled) }
                .padding(vertical = 15.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "wake word",
                style = JarvisTypography.bodyLight,
                color = palette.primary
            )
            MonochromeSwitch(
                checked = wakeWordEnabled,
                onCheckedChange = onToggleWakeWord
            )
        }
        HairlineDivider()

        // Row 4 - theme
        SettingsActionRow(
            label = "theme",
            value = "green",
            onClick = { onToggleTheme(!isDarkTheme) }
        )
        HairlineDivider()

        // Row 5 - phone control
        SettingsActionRow(
            label = "phone control",
            value = if (accessibilityOn) "on" else "off",
            onClick = onOpenPhoneControlExplainer
        )
        HairlineDivider()

        // Gola chena
        SettingsActionRow(
            label = "Gola chena",
            value = "Open",
            onClick = onOpenVoiceFeatures
        )
        HairlineDivider()

        // Row 6 - notifications access
        SettingsActionRow(
            label = "notifications",
            value = "allow",
            onClick = { runCatching { context.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) } }
        )
        HairlineDivider()


        // Row 7 - call screening role
        val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
        SettingsActionRow(
            label = "call screening",
            value = "allow",
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val rm = context.getSystemService(RoleManager::class.java)
                    if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && !rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) {
                        runCatching { roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)) }
                    }
                }
            }
        )
        HairlineDivider()


        // v40: Back tap / Scam shield / Energy mode
        var backTapOn by remember { mutableStateOf(JarvisPreferences(context).isBackTapEnabled()) }
        var backSens by remember { mutableStateOf(JarvisPreferences(context).getBackTapSensitivity()) }
        var scamOn by remember { mutableStateOf(JarvisPreferences(context).isScamShieldEnabled()) }
        var energyOn by remember { mutableStateOf(JarvisPreferences(context).isEnergyAwareEnabled()) }
        var subtitleOn by remember { mutableStateOf(JarvisPreferences(context).isLiveSubtitleEnabled()) }
        SettingsActionRow(label = "Back tap", value = if (backTapOn) "On" else "Off", onClick = { backTapOn = !backTapOn; JarvisPreferences(context).setBackTapEnabled(backTapOn) })
        HairlineDivider()
        SettingsActionRow(label = "Back tap sensitivity", value = when(backSens){1->"Low";3->"Very high";else->"High"}, onClick = { backSens = if (backSens>=3) 1 else backSens+1; JarvisPreferences(context).setBackTapSensitivity(backSens) })
        HairlineDivider()
        SettingsActionRow(label = "Scam shield", value = if (scamOn) "On" else "Off", onClick = { scamOn = !scamOn; JarvisPreferences(context).setScamShieldEnabled(scamOn) })
        HairlineDivider()
        SettingsActionRow(label = "Energy mode", value = if (energyOn) "On" else "Off", onClick = { energyOn = !energyOn; JarvisPreferences(context).setEnergyAwareEnabled(energyOn) })
        HairlineDivider()
        SettingsActionRow(label = "Live subtitle", value = if (subtitleOn) "On" else "Off", onClick = { subtitleOn = !subtitleOn; JarvisPreferences(context).setLiveSubtitleEnabled(subtitleOn); if (!subtitleOn) com.jarvis.assistant.features.LiveSubtitleOverlay.hide(context) })
        HairlineDivider()

        // Fenrir style: Classic / Deep / Fun, each with Preview (real Fenrir,
        // user's own key, developer identity). Default Fun until chosen.
        var fenrirStyle by remember { mutableStateOf(JarvisPreferences(context).getFenrirStyle()) }
        var previewState by remember { mutableStateOf("") }
        for (style in listOf("Classic", "Deep", "Fun")) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (fenrirStyle == style) "$style ✓" else style,
                    style = JarvisTypography.bodyLight,
                    color = palette.primary,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        fenrirStyle = style
                        JarvisPreferences(context).setFenrirStyle(style)
                    }
                )
                Text(
                    text = if (previewState == style) "Playing" else "Preview",
                    style = JarvisTypography.statusMono,
                    color = palette.secondary,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        previewState = style
                        Thread({
                            val key = JarvisPreferences(context).getApiKey().orEmpty()
                            val ok = FenrirPreview.previewStyle(key, style)
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                previewState = if (ok) "" else "Failed"
                            }
                        }, "FenrirPreview").start()
                    }
                )
            }
            HairlineDivider()
        }
        if (previewState == "Failed") {
            Text(
                text = "Preview failed - internet / api key check karo",
                style = JarvisTypography.statusMono,
                color = palette.secondary
            )
        }
    }
}


@Composable
private fun SettingsActionRow(
    label: String,
    value: String,
    onClick: () -> Unit
) {
    val palette = LocalJarvisPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 15.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = JarvisTypography.bodyLight,
            color = palette.primary
        )
        Text(
            text = value,
            style = JarvisTypography.statusMono,
            color = palette.secondary
        )
    }
}
