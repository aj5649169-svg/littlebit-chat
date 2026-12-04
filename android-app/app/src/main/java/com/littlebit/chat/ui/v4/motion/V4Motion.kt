package com.littlebit.chat.ui.v4.motion

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.littlebit.chat.data.SettingsStore
import com.littlebit.chat.ui.theme.rememberSystemAnimationsDisabled
import kotlinx.coroutines.isActive

/**
 * The exact easings and durations the A/C/BK catalogues name.
 *
 * Components take their timing from here, so a spec change is one edit and the
 * catalogue in `docs/v4.0.0/TRACEABILITY.md` stays the single reference.
 */
/**
 * The single motion policy for the process. Provided once by `LittleBitTheme`
 * and read by every animated component, so the effective level can never differ
 * between two surfaces in the same frame.
 */
val LocalV4Motion = staticCompositionLocalOf { V4MotionPolicy() }

object V4Ease {
    /** Primary architectural entrance: `CubicBezier(0.16, 1, 0.3, 1)`. */
    val Arch: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

    /** Structural state change: `CubicBezier(0.2, 0, 0, 1)`. */
    val Struct: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Collapse / dismissal: `CubicBezier(0.4, 0, 1, 1)`. */
    val Exit: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    val Linear: Easing = LinearEasing
}

object V4Spring {
    val Press: androidx.compose.animation.core.SpringSpec<Float> =
        spring(dampingRatio = 0.8f, stiffness = 600f)
    val Sheet: androidx.compose.animation.core.SpringSpec<Float> =
        spring(dampingRatio = 0.82f, stiffness = 420f)
    val Stamp: androidx.compose.animation.core.SpringSpec<Float> =
        spring(dampingRatio = 0.7f, stiffness = 500f)
    val Medium: androidx.compose.animation.core.SpringSpec<Float> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
}

/**
 * Reads real device pressure so heavy execution can simplify decoration without
 * touching the saved preference.
 *
 * Event-driven on purpose: power-saver transitions, thermal status changes and
 * low-memory callbacks update the value, so a calm device does no periodic work
 * at all. Only while the platform reports low memory does a slow re-check run,
 * and it stops by itself once memory recovers.
 */
@Composable
fun rememberDevicePressure(): DevicePressure {
    val context = LocalContext.current
    val pressure = remember(context) { mutableStateOf(DevicePressure()) }

    DisposableEffect(context) {
        fun sample() {
            pressure.value = readDevicePressure(context)
        }
        sample()

        val memoryCallbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) sample()
            }

            override fun onLowMemory() = sample()

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        context.registerComponentCallbacks(memoryCallbacks)

        val powerReceiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) = sample()
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(
                context,
                powerReceiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.isSuccess

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val thermalListener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            val listener = PowerManager.OnThermalStatusChangedListener { sample() }
            runCatching { powerManager.addThermalStatusListener(listener) }
            listener
        } else {
            null
        }

        onDispose {
            context.unregisterComponentCallbacks(memoryCallbacks)
            if (registered) runCatching { context.unregisterReceiver(powerReceiver) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalListener != null) {
                runCatching { powerManager?.removeThermalStatusListener(thermalListener) }
            }
        }
    }

    LaunchedEffect(pressure.value.memory) {
        if (!pressure.value.memory) return@LaunchedEffect
        while (isActive) {
            delay(5_000.milliseconds)
            pressure.value = readDevicePressure(context)
        }
    }

    return pressure.value
}

/** One coarse, allocation-light pressure read. Never a performance measurement. */
private fun readDevicePressure(context: Context): DevicePressure {
    val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val activity = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memory = ActivityManager.MemoryInfo()
    activity?.getMemoryInfo(memory)
    val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && power != null) {
        runCatching { power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE }.getOrDefault(false)
    } else {
        false
    }
    val lowMemory = memory.lowMemory ||
        (memory.totalMem > 0L && memory.availMem.toFloat() / memory.totalMem < 0.12f)
    return DevicePressure(
        powerSave = power?.isPowerSaveMode == true,
        thermal = thermal,
        memory = lowMemory,
    )
}

data class DevicePressure(
    val powerSave: Boolean = false,
    val thermal: Boolean = false,
    val memory: Boolean = false,
) {
    val any: Boolean get() = powerSave || thermal || memory
}

/**
 * Builds the effective motion policy from the saved preferences and the live
 * system signals. Composition-only: nothing here touches the engine.
 */
@Composable
fun rememberV4MotionPolicy(
    settings: SettingsStore,
    inferenceActive: Boolean = false,
    imageActive: Boolean = false,
): V4MotionPolicy {
    val systemDisabled = rememberSystemAnimationsDisabled()
    val pressure = rememberDevicePressure()
    return V4MotionPolicy(
        quality = MotionQuality.byLabel(settings.v4MotionQuality),
        cinematics = CinematicMode.byLabel(settings.v4Cinematics),
        sensorMotionPreference = settings.v4SensorMotion,
        hapticsEnabled = settings.haptics,
        appReduceMotion = settings.reduceMotion,
        systemAnimationsDisabled = systemDisabled,
        heavyLoad = pressure.any,
        inferenceActive = inferenceActive,
        imageActive = imageActive,
        memoryPressure = pressure.memory,
    )
}

/**
 * A2 "Brutalist Button Press": the control steps `(+2dp, +2dp)` on press and
 * springs back. Reduced motion keeps the pointer feedback but removes travel.
 */
@Composable
fun Modifier.v4PressOffset(
    interactionSource: MutableInteractionSource,
    distance: Dp = 2.dp,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val policy = LocalV4Motion.current
    if (policy.reduced) return this
    val travel by animateDpAsState(
        targetValue = if (pressed) distance else 0.dp,
        animationSpec = if (pressed) {
            tween<Dp>(100, easing = V4Ease.Struct)
        } else {
            spring<Dp>(dampingRatio = 0.8f, stiffness = 600f)
        },
        label = "v4-press",
    )
    return this.graphicsLayer {
        translationX = travel.toPx()
        translationY = travel.toPx()
    }
}

/**
 * A143 "Structural Divider Draw": a rule grows from its left anchor once.
 */
@Composable
fun Modifier.v4RuleDraw(drawn: Boolean = true): Modifier {
    val policy = LocalV4Motion.current
    val scale = remember { Animatable(0f) }
    LaunchedEffect(drawn, policy) {
        val target = if (drawn) 1f else 0f
        if (policy.reduced) scale.snapTo(target) else scale.animateTo(
            targetValue = target,
            animationSpec = tween(policy.duration(220), easing = V4Ease.Arch),
        )
    }
    return this.graphicsLayer {
        scaleX = scale.value
        transformOrigin = TransformOrigin(0f, 0.5f)
    }
}

/**
 * A11/A52 stacked entrance: `translateY(10dp) -> 0`, `alpha 0 -> 1`.
 *
 * [index] is the item's position in its group; the stagger is 30 ms. Items
 * beyond six share the last delay so a long list never queues a slow cascade.
 */
@Composable
fun Modifier.v4StaggerEnter(index: Int, staggerMs: Int = 30, travelDp: Float = 10f): Modifier {
    val policy = LocalV4Motion.current
    val progress = remember { Animatable(0f) }
    // Key on the saved preferences only. The policy value also changes when
    // inference starts or stops, and that must not replay an entrance that the
    // reader has already seen.
    LaunchedEffect(index, policy.reduced, policy.quality) {
        if (policy.reduced) {
            progress.snapTo(1f)
        } else {
            val delay = (index.coerceAtMost(6) * staggerMs).toLong()
            progress.snapTo(0f)
            kotlinx.coroutines.delay(delay.milliseconds)
            progress.animateTo(1f, tween(policy.duration(220), easing = V4Ease.Arch))
        }
    }
    return this.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * travelDp * density
    }
}

/**
 * One-shot decorative sweep (A06/A58/A79/A126) driven by the UI clock.
 *
 * It starts and stops with [active] and is skipped entirely under reduced
 * motion, where the caller draws a static rule instead. It never reports
 * progress: the loop is acknowledgement, not measurement.
 */
@Composable
fun rememberV4Sweep(active: Boolean, durationMs: Int = 900): State<Float> {
    val policy = LocalV4Motion.current
    val progress = remember { Animatable(0f) }
    val running = active && policy.allowContinuousLoops
    LaunchedEffect(running, durationMs) {
        if (!running) {
            progress.snapTo(0f)
            return@LaunchedEffect
        }
        while (isActive) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMs, easing = V4Ease.Linear))
        }
    }
    // A State, not a Float: callers that read this during composition would
    // recompose at frame rate. Reading it inside graphicsLayer/draw keeps the
    // cost in the draw phase, where the value actually changes.
    val sweep = remember { derivedStateOf { progress.value } }
    return sweep
}

/**
 * A107 "Truthful Amplitude Bars" input: real RMS only.
 *
 * A null sample means the platform gave no amplitude, and the caller must show
 * the idle rule (A108) rather than an invented waveform.
 */
@Composable
fun rememberV4Haptics(): V4Haptics {
    val feedback = LocalHapticFeedback.current
    val policy = LocalV4Motion.current
    return remember(feedback, policy) { V4Haptics(feedback, policy.allowHaptics) }
}

/** Haptic gate: one place decides whether a pulse may fire. */
class V4Haptics internal constructor(
    private val feedback: HapticFeedback,
    private val enabled: Boolean,
) {
    /** Threshold tick (A117 detents, A12 snap, A13 commit). */
    fun tick() {
        if (enabled) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    /** Confirmation (C01 structural lock, A148 sync flash). */
    fun confirm() {
        if (enabled) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
    }
}
