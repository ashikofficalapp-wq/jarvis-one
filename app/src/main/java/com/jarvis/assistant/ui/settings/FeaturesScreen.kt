package com.jarvis.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.assistant.features.SpeakerGuard
import com.jarvis.assistant.ui.theme.JarvisTypography
import com.jarvis.assistant.ui.theme.LocalJarvisPalette

/**
 * Gola chena (record a person's voice in the app, saved in the
 * app; only saved voices are answered). Small UI, First letter
 * capital.
 */
@Composable
fun FeaturesScreen(onBack: () -> Unit) {
    val palette = LocalJarvisPalette.current
    val context = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
            .verticalScroll(rememberScrollState())
    ) {
        SettingsTopBar(title = "Voice", backLabel = "Done", onBack = onBack)
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = "Gola chena",
            style = JarvisTypography.bodyLight, color = palette.primary
        )
        Text(
            text = "Record voice in app, saved in app. Only saved voices answered",
            style = JarvisTypography.statusMono, color = palette.secondary
        )
        Spacer(modifier = Modifier.height(10.dp))
        var recording by remember { mutableStateOf(false) }
        Text(
            text = if (recording) "Recording, speak now" else "Record my voice",
            fontSize = 14.sp,
            color = palette.background,
            modifier = Modifier
                .background(palette.primary)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (!recording) {
                        recording = true
                        status = "Recording 4 seconds, speak"
                        Thread({
                            val ok = SpeakerGuard.recordAndSave(
                                context, "Ashik Bhaiya", 4
                            )
                            android.os.Handler(
                                android.os.Looper.getMainLooper()
                            ).post {
                                recording = false
                                status = if (ok) "Voice saved in app"
                                    else "Recording failed, mic check"
                                refresh++
                            }
                        }, "JarvisGolaChena").start()
                    }
                }
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))
        val prints = SpeakerGuard.prints(context)
        if (prints.isEmpty()) {
            Text(
                text = "No saved voice yet",
                style = JarvisTypography.statusMono, color = palette.secondary
            )
        } else {
            val grouped = prints.groupBy { it.name }
            for ((name, list) in grouped) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = name + " (" + list.size + ")",
                        style = JarvisTypography.bodyLight,
                        color = palette.primary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Remove",
                        style = JarvisTypography.statusMono,
                        color = palette.secondary,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            SpeakerGuard.remove(context, name)
                            status = name + " voice removed"
                            refresh++
                        }.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
                HairlineDivider()
            }
        }
        if (status.isNotBlank()) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = status,
                style = JarvisTypography.statusMono, color = palette.secondary
            )
        }
    }
}
