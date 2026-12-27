package com.jarvis.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.jarvis.assistant.service.JarvisAccessibilityService
import com.jarvis.assistant.service.JarvisController
import com.jarvis.assistant.ui.home.HomeScreen
import com.jarvis.assistant.ui.settings.AccessibilityExplainerView
import com.jarvis.assistant.ui.settings.FeaturesScreen
import com.jarvis.assistant.ui.settings.ApiKeyEntryView
import com.jarvis.assistant.ui.settings.SettingsScreen
import com.jarvis.assistant.ui.settings.VoicePickerScreen
import com.jarvis.assistant.ui.theme.JarvisTheme
import com.jarvis.assistant.ui.theme.JarvisTypography
import com.jarvis.assistant.ui.theme.LocalJarvisPalette

class MainActivity : ComponentActivity() {

    private enum class Route {
        HOME,
        SETTINGS,
        API_KEY,
        VOICE_PICKER,
        ACCESSIBILITY_EXPLAINER,
        VOICE_FEATURES
    }

    private lateinit var controller: JarvisController
    private var showPermissionPage by mutableStateOf(false)
    private var permissionPageDismissed = false
    private var permissionRefreshTick by mutableStateOf(0)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        controller.syncWakeWordServiceState()
        refreshSpecialPermissionPrompt()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = JarvisController.getInstance(applicationContext)
        requestStartupPermissions()

        setContent {
            val isDark by controller.prefs.isDarkThemeFlow.collectAsState()
            val orbState by controller.orbState.collectAsState()
            val audioLevel by controller.audioLevel.collectAsState()
            val hasApiKey by controller.prefs.hasApiKeyFlow.collectAsState()
            val maskedKey by controller.prefs.maskedApiKeyFlow.collectAsState()
            val selectedVoice by controller.prefs.voiceFlow.collectAsState()
            val wakeWordEnabled by controller.prefs.wakeWordEnabledFlow.collectAsState()
            val transientError by controller.transientError.collectAsState()
            val persona by controller.personaFlow.collectAsState()
            val subtitle by controller.subtitle.collectAsState()

            var route by remember { mutableStateOf(Route.HOME) }

            BackHandler(enabled = route != Route.HOME) {
                route = when (route) {
                    Route.API_KEY, Route.VOICE_PICKER, Route.ACCESSIBILITY_EXPLAINER, Route.VOICE_FEATURES -> Route.SETTINGS
                    Route.SETTINGS -> Route.HOME
                    Route.HOME -> Route.HOME
                }
            }

            JarvisTheme(isDark = isDark) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = route,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(220)) togetherWith
                                fadeOut(animationSpec = tween(180))
                        },
                        label = "jarvis_nav"
                    ) { currentRoute ->
                        when (currentRoute) {
                            Route.HOME -> HomeScreen(
                                orbState = orbState,
                                audioLevel = audioLevel,
                                hasApiKey = hasApiKey,
                                transientError = transientError,
                                persona = persona,
                                subtitle = subtitle,
                                onSelectPersona = { selected ->
                                    controller.switchPersonaFromTap(selected)
                                },
                                onOrbTap = { controller.toggleManualSession() },
                                onOpenSettings = { route = Route.SETTINGS }
                            )

                            Route.SETTINGS -> SettingsScreen(
                                maskedApiKey = maskedKey,
                                selectedVoice = selectedVoice,
                                currentAssistant = persona.displayName,
                                wakeWordEnabled = wakeWordEnabled,
                                isDarkTheme = isDark,
                                onBack = { route = Route.HOME },
                                onOpenApiKey = { route = Route.API_KEY },
                                onOpenVoicePicker = { route = Route.VOICE_PICKER },
                                onToggleWakeWord = { enabled ->
                                    controller.prefs.setWakeWordEnabled(enabled)
                                    controller.syncWakeWordServiceState()
                                },
                                onToggleTheme = { dark ->
                                    controller.prefs.setDarkTheme(dark)
                                },
                                onOpenPhoneControlExplainer = {
                                    route = Route.ACCESSIBILITY_EXPLAINER
                                },
                                onOpenVoiceFeatures = {
                                    route = Route.VOICE_FEATURES
                                }
                            )

                            Route.API_KEY -> ApiKeyEntryView(
                                initialKey = controller.prefs.getApiKey().orEmpty(),
                                onSave = { key ->
                                    controller.prefs.setApiKey(key)
                                    route = Route.SETTINGS
                                },
                                onClear = {
                                    controller.prefs.clearApiKey()
                                },
                                onCancel = { route = Route.SETTINGS }
                            )

                            Route.VOICE_PICKER -> VoicePickerScreen(
                                prefs = controller.prefs,
                                selectedVoice = selectedVoice,
                                onSelectVoice = { voice -> controller.prefs.setVoice(voice) },
                                onBack = { route = Route.SETTINGS }
                            )

                            Route.ACCESSIBILITY_EXPLAINER -> AccessibilityExplainerView(
                                onBack = { route = Route.SETTINGS }
                            )

                            Route.VOICE_FEATURES -> FeaturesScreen(
                                onBack = { route = Route.SETTINGS }
                            )
                        }
                    }

                    if (showPermissionPage) {
                        PermissionPageOverlay(
                            refreshTick = permissionRefreshTick,
                            onAllowRuntime = { requestStartupPermissions() },
                            onOpenAccessibility = { openAccessibilitySettings() },
                            onOpenAppInfo = { openAppInfo() },
                            onAllowSpecial = { name -> openSpecialPermissionSettings(name) },
                            onAllowBattery = { openBatteryExemptionSettings() },
                            onContinue = {
                                permissionPageDismissed = true
                                showPermissionPage = false
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        controller.ensureSensorGuard()
        controller.syncWakeWordServiceState()
        refreshSpecialPermissionPrompt()
    }

    // Android special permissions cannot be self-granted silently by a normal app.
    // Closest lawful flow: on open, if one is missing show ONE clear prompt whose
    // button opens the exact system page for Jarvis; on return onResume re-checks
    // automatically and the prompt disappears once it is ON. Never loops: a
    // dismissed permission is not shown again during this app open.
    private fun refreshSpecialPermissionPrompt() {
        permissionRefreshTick++
        showPermissionPage = !permissionPageDismissed && hasMissingPermission()
    }

    private fun hasMissingPermission(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ||
            !JarvisAccessibilityService.isEnabled(this) ||
            !Settings.canDrawOverlays(this) ||
            !Settings.System.canWrite(this) ||
            !pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun openSpecialPermissionSettings(permissionName: String) {
        val action = if (permissionName == SPECIAL_MODIFY_SETTINGS) {
            Settings.ACTION_MANAGE_WRITE_SETTINGS
        } else {
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION
        }
        val intent = Intent(action, Uri.parse("package:$packageName"))
        runCatching { startActivity(intent) }.onFailure {
            runCatching { startActivity(Intent(action)) }
        }
    }

    private fun openAccessibilitySettings() {
        runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    }

    private fun openAppInfo() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:$packageName"))
            )
        }
    }

    private fun requestStartupPermissions() {
        val needed = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= 33) {
            needed.add(Manifest.permission.READ_MEDIA_IMAGES)
            needed.add(Manifest.permission.READ_MEDIA_VIDEO)
            needed.add(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            controller.syncWakeWordServiceState()
            refreshSpecialPermissionPrompt()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryExemptionSettings() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }
}


private const val SPECIAL_MODIFY_SETTINGS = "Modify system settings"
private const val SPECIAL_DISPLAY_OVER_APPS = "Display over other apps"

/**
 * New-style permission page: ONE page listing every permission with its
 * live On/Off state and an Allow button per row, like modern apps.
 * Returning from any system page re-checks automatically (onResume);
 * the page disappears by itself once everything is On.
 */
@Composable
private fun PermissionPageOverlay(
    refreshTick: Int,
    onAllowRuntime: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onAllowSpecial: (String) -> Unit,
    onAllowBattery: () -> Unit,
    onContinue: () -> Unit
) {
    val palette = LocalJarvisPalette.current
    val onePx = with(LocalDensity.current) { 1.toDp() }
    val context = androidx.compose.ui.platform.LocalContext.current
    // refreshTick read so rows recompute after returning from Settings.
    @Suppress("UNUSED_EXPRESSION") refreshTick
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val rows = listOf(
        Triple("Microphone", "Jarvis hears your voice",
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) to onAllowRuntime,
        Triple("Notifications", "Jarvis stays ready in background",
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) to onAllowRuntime,
        Triple("Phone control", "Screen dekhe tap, type, scroll",
            JarvisAccessibilityService.isEnabled(context)) to onOpenAccessibility,
        Triple("Display over other apps", "App khulte ar screen-e dekhate",
            Settings.canDrawOverlays(context)) to { onAllowSpecial(SPECIAL_DISPLAY_OVER_APPS) },
        Triple("Modify system settings", "Brightness ar volume bodlate",
            Settings.System.canWrite(context)) to { onAllowSpecial(SPECIAL_MODIFY_SETTINGS) },
        Triple("Battery unrestricted", "Screen off thakleo wake name shunbe",
            pm.isIgnoringBatteryOptimizations(context.packageName)) to onAllowBattery
    )
    Box(
        modifier = Modifier.fillMaxSize()
            .background(palette.background)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(text = "Permissions", style = JarvisTypography.titleLight, color = palette.primary)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Jarvis thik moto kaj korte ei permission gulo On koro. Allow chaple thik page khulbe, On kore fire aslei ekhane On dekhabe.",
                style = JarvisTypography.bodyLight, color = palette.secondary
            )
            Spacer(modifier = Modifier.height(16.dp))
            rows.forEach { (info, action) ->
                val (name, why, on) = info
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = name, style = JarvisTypography.bodyLight, color = palette.primary)
                        Text(text = why, style = JarvisTypography.statusMono, color = palette.secondary)
                    }
                    if (on) {
                        Text(text = "On", style = JarvisTypography.statusMono, color = palette.primary)
                    } else {
                        Text(
                            text = "Allow",
                            style = JarvisTypography.statusMono,
                            color = palette.background,
                            modifier = Modifier.background(palette.primary)
                                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = action)
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
                Box(modifier = Modifier.fillMaxWidth().height(onePx).background(palette.divider))
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Phone control na khulle: App info, teen dot, Allow restricted settings On, tarpor Phone control Allow.",
                style = JarvisTypography.bodyLight, color = palette.secondary
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = "App info", style = JarvisTypography.statusMono, color = palette.secondary,
                    modifier = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onOpenAppInfo)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                Text(
                    text = "Continue", style = JarvisTypography.statusMono, color = palette.primary,
                    modifier = Modifier.border(onePx, palette.primary)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onContinue)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}
