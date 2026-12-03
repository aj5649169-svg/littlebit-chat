package com.littlebit.chat.ui.v4

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

/**
 * A bounded, normalised device tilt in `-1f..1f`.
 *
 * The value is filtered acceleration/orientation, never a raw sensor sample:
 * callers multiply it by the small displacement the design allows (±3.5 dp for
 * surfaces, ±3° for a book cover). No screen depends on a sensor being present.
 */
@Immutable
data class V4SensorTilt(val x: Float = 0f, val y: Float = 0f) {
    companion object {
        val Zero = V4SensorTilt()
    }
}

/**
 * Optional A149/A150/A104 motion.
 *
 * Registration follows the screen lifecycle: the listener runs only between
 * ON_START and ON_STOP, and only when [enabled] is true. [enabled] is the
 * effective policy (`V4MotionPolicy.allowSensorMotion`), so reduced motion,
 * battery/thermal pressure and active inference all disable the sensor without
 * changing the saved preference. A device with neither a rotation vector nor an
 * accelerometer simply keeps [V4SensorTilt.Zero].
 */
@Composable
fun rememberV4SensorTilt(enabled: Boolean): State<V4SensorTilt> {
    val context = LocalContext.current
    // The hosting activity is the lifecycle owner; no extra lifecycle-compose
    // artifact is needed for one sensor registration.
    val lifecycle = (context as? LifecycleOwner)?.lifecycle
    val state = remember { mutableStateOf(V4SensorTilt.Zero) }

    DisposableEffect(enabled, lifecycle) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (manager == null || sensor == null || lifecycle == null) {
            onDispose { }
        } else {
            var listening = false
            val listener = object : SensorEventListener {
                private var filteredX = 0f
                private var filteredY = 0f

                override fun onSensorChanged(event: SensorEvent) {
                    val vector = when (event.sensor.type) {
                        Sensor.TYPE_ROTATION_VECTOR -> {
                            val rotation = FloatArray(9)
                            SensorManager.getRotationMatrixFromVector(rotation, event.values)
                            val orientation = FloatArray(3)
                            SensorManager.getOrientation(rotation, orientation)
                            // Roll and pitch, normalised against a comfortable
                            // 20° usable range, clamped so a flat phone is calm.
                            (orientation[2] / 0.35f).coerceIn(-1f, 1f) to
                                (orientation[1] / 0.35f).coerceIn(-1f, 1f)
                        }
                        Sensor.TYPE_ACCELEROMETER -> {
                            val ax = -event.values[0] / SensorManager.GRAVITY_EARTH
                            val ay = -event.values[1] / SensorManager.GRAVITY_EARTH
                            (ax * 2f).coerceIn(-1f, 1f) to (ay * 2f).coerceIn(-1f, 1f)
                        }
                        else -> 0f to 0f
                    }
                    filteredX += (vector.first - filteredX) * 0.22f
                    filteredY += (vector.second - filteredY) * 0.22f
                    state.value = V4SensorTilt(filteredX, filteredY)
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }

            fun start() {
                if (!listening && enabled) {
                    listening = manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
                }
            }

            fun stop() {
                if (listening) {
                    manager.unregisterListener(listener)
                    listening = false
                }
                state.value = V4SensorTilt.Zero
            }

            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> start()
                    Lifecycle.Event.ON_STOP -> stop()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start()

            onDispose {
                lifecycle.removeObserver(observer)
                stop()
            }
        }
    }
    return state
}
