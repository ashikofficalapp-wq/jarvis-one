package com.jarvis.assistant.ui.home

import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.jarvis.assistant.data.Persona
import com.jarvis.assistant.ui.orb.JarvisOrb
import com.jarvis.assistant.ui.orb.OrbState
import com.jarvis.assistant.ui.theme.JarvisTypography
import com.jarvis.assistant.ui.theme.LocalJarvisPalette
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Five assistants, each its own interface on pure black, exactly as
 * the approved v14 preview: Jarvis original blue dot orb, Angel
 * golden wings flapping, Anisha/Maya full-body seated anime girls, human-like
 * hand gestures while talking, live subtitle below,
 * Kuttus orange paw emblem bouncing. Thin small linear bars under
 * Jarvis/Angel/Kuttus only. No plus-sign sparkle effects anywhere.
 * Small gear top-right; bottom round selector buttons hold each
 * assistant's original picture, name below, active highlighted.
 */
@Composable
fun HomeScreen(
    orbState: OrbState,
    audioLevel: Float,
    hasApiKey: Boolean,
    transientError: String?,
    persona: Persona,
    subtitle: String? = null,
    onSelectPersona: (Persona) -> Unit,
    onOrbTap: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val palette = LocalJarvisPalette.current
    val personaColor = Color(persona.colorArgb)
    val isGirl = persona == Persona.ANISHA || persona == Persona.MAYA

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (isGirl) {
            GirlDesign(
                persona = persona,
                state = orbState,
                audioLevel = audioLevel,
                onClick = onOrbTap,
                modifier = Modifier.fillMaxSize()
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 20.dp)
        ) {
            if (!isGirl) {
                Spacer(modifier = Modifier.weight(0.85f))
                PersonaDesign(
                    persona = persona,
                    state = orbState,
                    audioLevel = audioLevel,
                    onClick = onOrbTap
                )
                Spacer(modifier = Modifier.height(34.dp))
                LinearBars(
                    state = orbState,
                    audioLevel = audioLevel,
                    color = personaColor
                )
                Spacer(modifier = Modifier.weight(1.15f))
            } else {
                Spacer(modifier = Modifier.weight(1f))
                if (!subtitle.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = subtitle,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }

            PersonaSelector(
                current = persona,
                onSelectPersona = onSelectPersona
            )
            Spacer(modifier = Modifier.height(4.dp))
        }

        val note = when {
            !transientError.isNullOrBlank() -> transientError
            !hasApiKey -> "Add your api key in settings"
            else -> null
        }
        if (note != null) {
            Text(
                text = note,
                style = JarvisTypography.statusMono,
                color = palette.secondary,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .safeDrawingPadding()
                    .padding(top = 26.dp, start = 16.dp, end = 64.dp)
            )
        }

        Text(
            text = "⚙",
            fontSize = 24.sp,
            color = Color(0xFFBDBDBD),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .safeDrawingPadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenSettings
                )
                .padding(top = 16.dp, end = 20.dp)
        )
    }
}

@Composable
private fun rememberAssetBitmap(assetFile: String?): ImageBitmap? {
    val context = LocalContext.current
    return remember(assetFile) {
        if (assetFile == null) null else runCatching {
            context.assets.open(assetFile).use { input ->
                BitmapFactory.decodeStream(input)?.asImageBitmap()
            }
        }.getOrNull()
    }
}

/** Shared animation clock: elapsed seconds + smoothed audio level. */
@Composable
private fun rememberAnimClock(
    persona: Persona,
    audioLevel: Float
): Pair<Float, Float> {
    val currentAudio by rememberUpdatedState(audioLevel.coerceIn(0f, 1f))
    var elapsed by remember(persona) { mutableFloatStateOf(0f) }
    var smoothed by remember(persona) { mutableFloatStateOf(0f) }
    LaunchedEffect(persona) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos == 0L) {
                    lastNanos = frameNanos
                    return@withFrameNanos
                }
                val dt = ((frameNanos - lastNanos) / 1_000_000_000f)
                    .coerceIn(0f, 0.05f)
                lastNanos = frameNanos
                elapsed += dt
                val damp = 1f - exp(-16f * dt)
                smoothed += (currentAudio - smoothed) * damp
            }
        }
    }
    return elapsed to smoothed
}

/**
 * Anisha/Maya: ANIME look kept, FULL BODY seated on a chair, zoomed
 * out so the complete body is visible on black. Gestures move like
 * a human talking: while SPEAKING she cycles one-hand / both-hands
 * / base frames with smooth crossfades, timing and choice driven
 * by the real speech level and pauses (louder = both hands, pause
 * = settle to base); while LISTENING/THINKING she holds the
 * thinking pose; IDLE she sits calm with breathing only - no
 * constant automatic looping while silent. Subtitle below shows
 * the exact spoken words (drawn by HomeScreen).
 */
@Composable
private fun GirlDesign(
    persona: Persona,
    state: OrbState,
    audioLevel: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val frames = listOf("base", "one", "both", "think").map { name ->
        rememberAssetBitmap("persona/${persona.key}_$name.webp")
    }
    val baseBitmap = frames[0] ?: rememberAssetBitmap(persona.assetFile)
    if (baseBitmap == null) {
        Box(modifier = modifier.background(Color.Black))
        return
    }
    val (elapsed, smoothed) = rememberAnimClock(persona, audioLevel)
    val twoPi = (2.0 * PI).toFloat()
    val speaking = state == OrbState.SPEAKING
    val listening = state == OrbState.LISTENING ||
        state == OrbState.THINKING
    val currentLevel by rememberUpdatedState(smoothed)
    var frameIndex by remember(persona) { mutableIntStateOf(0) }

    // Human-like gesture brain: gestures only while talking, chosen
    // by voice loudness with natural pauses; thinking while
    // listening; calm base while idle.
    LaunchedEffect(persona, state) {
        when {
            speaking -> {
                var step = 0
                while (true) {
                    val level = currentLevel
                    frameIndex = when {
                        // Pause in speech: settle like a person.
                        level < 0.05f -> 0
                        // Loud/emphatic: both hands talk.
                        level > 0.34f -> 2
                        // Normal talk: alternate one-hand and base.
                        step % 2 == 0 -> 1
                        else -> 0
                    }
                    step++
                    // 600-900 ms per gesture, quicker when louder.
                    delay((880f - 280f * level.coerceIn(0f, 1f)).toLong())
                }
            }
            listening -> frameIndex = 3
            else -> frameIndex = 0
        }
    }

    val sway = if (speaking) 1.1f * sin(elapsed * twoPi / 3.4f)
        else 0.5f * sin(elapsed * twoPi / 4.8f)
    val breathe = 1f + (if (speaking) 0.014f else 0.008f) *
        (0.5f + 0.5f * sin(elapsed * twoPi / 2.8f)) +
        if (speaking) smoothed * 0.008f else 0f
    val bob = (if (speaking) 5f else 2.5f) * sin(elapsed * twoPi / 2.8f)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick
        )
    ) {
        Crossfade(
            targetState = frameIndex,
            animationSpec = tween(durationMillis = 280),
            label = "girlGesture",
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = 130.dp)
                .fillMaxWidth(0.94f)
                .aspectRatio(1f)
                .graphicsLayer {
                    rotationZ = sway
                    scaleX = breathe
                    scaleY = breathe
                    translationY = bob
                }
        ) { index ->
            Image(
                bitmap = frames.getOrNull(index) ?: baseBitmap,
                contentDescription = persona.displayName,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/** Centre design for Jarvis (drawn orb), Angel (flapping wings) and
 *  Kuttus (bouncing paw), with a soft expanding pulse ring. */
@Composable
private fun PersonaDesign(
    persona: Persona,
    state: OrbState,
    audioLevel: Float,
    onClick: () -> Unit
) {
    val (elapsed, smoothed) = rememberAnimClock(persona, audioLevel)
    val twoPi = (2.0 * PI).toFloat()
    val color = Color(persona.colorArgb)

    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(310.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            for (k in 0..1) {
                val phase = ((elapsed / 3f) + k * 0.5f) % 1f
                val radius = size.minDimension * (0.34f + 0.16f * phase)
                drawCircle(
                    color = color.copy(alpha = 0.28f * (1f - phase)),
                    radius = radius,
                    style = Stroke(width = 2f)
                )
            }
        }
        if (persona == Persona.JARVIS || persona.assetFile == null) {
            JarvisOrb(
                state = state,
                audioLevel = audioLevel,
                pulseEnabled = true,
                size = 290.dp,
                onClick = onClick
            )
            return@Box
        }
        val bitmap = rememberAssetBitmap(persona.assetFile)
        if (bitmap == null) {
            JarvisOrb(
                state = state,
                audioLevel = audioLevel,
                pulseEnabled = true,
                size = 290.dp,
                onClick = onClick
            )
            return@Box
        }
        Image(
            bitmap = bitmap,
            contentDescription = persona.displayName,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(290.dp)
                .graphicsLayer {
                    when (persona) {
                        Persona.ANGEL -> {
                            val flap = sin(elapsed * twoPi / 1.6f)
                            scaleX = 0.97f + 0.09f * flap + smoothed * 0.03f
                            scaleY = 1f - 0.035f * flap
                            translationY = -13f * flap
                            rotationZ = 2f * sin(elapsed * twoPi / 3.2f)
                        }
                        Persona.KUTTUS -> {
                            val bounce = abs(sin(elapsed * twoPi / 2.2f))
                            val pulse = 0.95f + 0.09f * bounce +
                                smoothed * 0.04f
                            scaleX = pulse
                            scaleY = pulse
                            translationY = -11f * bounce
                            rotationZ = 3f * sin(elapsed * twoPi / 2.2f)
                        }
                        else -> Unit
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick
                )
        )
    }
}

/** Bottom selector: round buttons with each assistant's ORIGINAL
 *  picture inside, name below, active highlighted in its colour. */
@Composable
private fun PersonaSelector(
    current: Persona,
    onSelectPersona: (Persona) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth()
    ) {
        for (persona in Persona.ALL) {
            val active = persona == current
            val color = Color(persona.colorArgb)
            val thumb = rememberAssetBitmap(persona.thumbFile)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { onSelectPersona(persona) }
                ).padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.Black)
                        .border(
                            width = if (active) 2.dp else 1.dp,
                            color = if (active) color else Color(0xFF696969),
                            shape = CircleShape
                        )
                ) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb,
                            contentDescription = persona.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(if (active) 1f else 0.55f)
                        )
                    } else {
                        Text(
                            text = persona.displayName.first().toString(),
                            fontSize = 14.sp,
                            color = if (active) Color.White else Color(0xFFAAAAAA)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = persona.displayName,
                    fontSize = 11.sp,
                    color = if (active) Color.White else Color(0xFFA5A5A5)
                )
            }
        }
    }
}

/**
 * Thin SMALL linear music-player bars (never thick/big), heights
 * animated from the live audio level, in the persona colour.
 */
@Composable
private fun LinearBars(
    state: OrbState,
    audioLevel: Float,
    color: Color
) {
    val currentState by rememberUpdatedState(state)
    val currentAudio by rememberUpdatedState(audioLevel.coerceIn(0f, 1f))
    var elapsed by remember { mutableFloatStateOf(0f) }
    var smoothed by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos == 0L) {
                    lastNanos = frameNanos
                    return@withFrameNanos
                }
                val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = frameNanos
                elapsed += dt
                val damp = 1f - exp(-16f * dt)
                smoothed += (currentAudio - smoothed) * damp
            }
        }
    }

    Canvas(modifier = Modifier.size(width = 240.dp, height = 30.dp)) {
        val bars = 40
        val centreY = size.height / 2f
        val stepX = size.width / bars
        val activity = when (currentState) {
            OrbState.STANDBY -> 0.08f
            OrbState.THINKING -> 0.30f
            OrbState.LISTENING, OrbState.SPEAKING -> 0.20f + smoothed * 0.80f
        }
        for (i in 0 until bars) {
            val x = stepX * (i + 0.5f)
            val fromCentre = abs(i - (bars - 1) / 2f) / ((bars - 1) / 2f)
            val envelope = (1f - fromCentre * fromCentre).coerceAtLeast(0.05f)
            val wave = 0.35f + 0.65f * abs(sin(elapsed * 6f + i * 0.55f))
            val level = (activity * envelope * wave).coerceIn(0.03f, 1f)
            val half = (size.height / 2f) * level
            drawLine(
                color = color,
                start = Offset(x, centreY - half),
                end = Offset(x, centreY + half),
                strokeWidth = 2f,
                cap = StrokeCap.Round
            )
        }
    }
}
