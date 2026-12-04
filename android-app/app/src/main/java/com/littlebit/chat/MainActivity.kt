package com.littlebit.chat

import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.core.content.edit
import androidx.lifecycle.viewmodel.compose.viewModel
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.theme.LittleBitTheme
import com.littlebit.chat.ui.v4.V4App
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

/**
 * LittleBit Chat — v4.0.0 activity host.
 *
 * Responsibilities are deliberately narrow: crash capture, lifecycle forwarding
 * to the single [ChatViewModel], share/select-text intake, the keep-awake flag
 * and the one Compose theme. Navigation, screens and motion live in the v4
 * presentation layer; nothing here owns engine state, so a theme rebuild cannot
 * detach a model, a download or an active generation.
 */
class MainActivity : ComponentActivity() {

    private fun installCrashLogHandler() {
        val appContext = applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val trace = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
                // Build identity + cause chain (STAB-04): a release crash used to
                // land as "Thread/Time" plus an R8-obfuscated trace, so the
                // missing libllama_jni.so could not be identified from the report.
                File(appContext.filesDir, "last_crash.txt").writeText(
                    com.littlebit.chat.data.CrashLog.format(
                        threadName = thread.name,
                        timestampMillis = System.currentTimeMillis(),
                        trace = trace,
                        metadata = com.littlebit.chat.data.CrashLog.deviceMetadata(
                            versionName = BuildConfig.VERSION_NAME + " @" + BuildConfig.SOURCE_COMMIT,
                            versionCode = BuildConfig.VERSION_CODE,
                            flavor = BuildConfig.FLAVOR,
                            manufacturer = android.os.Build.MANUFACTURER,
                            model = android.os.Build.MODEL,
                            release = android.os.Build.VERSION.RELEASE,
                            sdk = android.os.Build.VERSION.SDK_INT,
                        ),
                        causeChain = com.littlebit.chat.data.CrashLog.causeChain(throwable),
                    ),
                )
            }
            if (previous != null) previous.uncaughtException(thread, throwable)
            else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
    }

    private val chat by lazy { androidx.lifecycle.ViewModelProvider(this)[ChatViewModel::class.java] }

    override fun onStart() {
        super.onStart()
        chat.foregrounded()
    }

    override fun onStop() {
        if (!isChangingConfigurations) chat.backgrounded()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        chat.onSystemMemoryPressure(level)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        // The activity is already running: replacing the stored intent first
        // keeps a later restart from replaying an older selection.
        setIntent(intent)
        stageSharedText(intent)
    }

    /**
     * Hands incoming share / select-text to the ViewModel, then consumes it.
     *
     * The payload is staged for confirmation rather than written into the
     * composer, and removing the extras means a repeated delivery of the same
     * intent cannot overwrite text typed after the first one.
     */
    private fun stageSharedText(intent: android.content.Intent?) {
        if (intent == null) return
        chat.receiveText(intent)
        intent.removeExtra(android.content.Intent.EXTRA_TEXT)
        intent.removeExtra(android.content.Intent.EXTRA_PROCESS_TEXT)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        installCrashLogHandler()
        if (savedInstanceState == null) stageSharedText(intent)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val permission = android.Manifest.permission.POST_NOTIFICATIONS
            val prefs = getSharedPreferences("notifications", MODE_PRIVATE)
            if (!prefs.getBoolean("asked", false) &&
                checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                prefs.edit { putBoolean("asked", true) }
                requestPermissions(arrayOf(permission), 11)
            }
        }
        setContent {
            val vm: ChatViewModel = viewModel()
            androidx.compose.runtime.DisposableEffect(vm.settings.keepAwake, vm.isGenerating) {
                val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                if (vm.settings.keepAwake && vm.isGenerating) window.addFlags(flag)
                onDispose { window.clearFlags(flag) }
            }
            LittleBitTheme(
                settings = vm.settings,
                inferenceActive = vm.isGenerating || vm.isPrefilling || vm.loadProgress >= 0f || vm.benchmarking,
                imageActive = vm.studioBusy,
            ) {
                Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
                    V4App(vm, freshLaunch = savedInstanceState == null)
                }
            }
        }
    }
}
