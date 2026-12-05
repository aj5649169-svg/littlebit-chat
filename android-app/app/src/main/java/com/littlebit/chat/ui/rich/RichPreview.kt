package com.littlebit.chat.ui.rich

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast

/**
 * T410: opens the standard-edition rich viewer without linking main code to it.
 *
 * The viewer is an Activity that exists only in the `standard` source set, so the
 * offline APK ships no WebView and keeps its zero-network manifest. Main reaches
 * it by component name; when the class is absent (offline) the launch is simply
 * unavailable and the card stays informational.
 *
 * Nothing privileged is passed: only a validated `https` URL or validated
 * coordinates, never JavaScript, HTML or a bridge token.
 */
object RichPreview {

    const val VIEWER_CLASS = "com.littlebit.chat.ui.rich.RichViewerActivity"

    const val EXTRA_MODE = "mode"
    const val EXTRA_URL = "url"
    const val EXTRA_LAT = "lat"
    const val EXTRA_LON = "lon"
    const val EXTRA_LABEL = "label"
    const val EXTRA_ZOOM = "zoom"

    const val MODE_LINK = "link"
    const val MODE_MAP = "map"

    fun openLink(context: Context, spec: RichSpec.Link): Boolean {
        val url = RichSpecParser.safeHttpsUrl(spec.url) ?: return false
        return launch(
            context,
            Intent().putExtra(EXTRA_MODE, MODE_LINK).putExtra(EXTRA_URL, url).putExtra(EXTRA_LABEL, spec.title),
        )
    }

    fun openMap(context: Context, spec: RichSpec.Map, label: String = spec.label): Boolean = launch(
        context,
        Intent()
            .putExtra(EXTRA_MODE, MODE_MAP)
            .putExtra(EXTRA_LAT, spec.latitude)
            .putExtra(EXTRA_LON, spec.longitude)
            .putExtra(EXTRA_LABEL, label)
            .putExtra(EXTRA_ZOOM, spec.zoom),
    )

    private fun launch(context: Context, intent: Intent): Boolean {
        intent.setClassName(context.packageName, VIEWER_CLASS)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            unavailable(context)
            false
        } catch (_: SecurityException) {
            unavailable(context)
            false
        }
    }

    private fun unavailable(context: Context) {
        Toast.makeText(context, "In-app preview is not available in this edition", Toast.LENGTH_SHORT).show()
    }
}
