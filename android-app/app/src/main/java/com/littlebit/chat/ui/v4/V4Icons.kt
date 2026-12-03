package com.littlebit.chat.ui.v4

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * The 26 original architectural icons, as native `ImageVector`s.
 *
 * Each path is the exact geometry from the master design system: 24x24
 * viewBox, 2-unit square-capped mitered strokes, fill only where the spec says
 * "solid accent fill". Icons are built once and reused through [androidx.compose.material3.Icon],
 * which applies the semantic tint, so a single vector serves both palettes and
 * every AMOLED step.
 *
 * Action icons the prototype omitted (back, import, save, check, warning,
 * overflow, chevron) are extended in the same language rather than falling back
 * to Material Symbols.
 */
object LbIcons {

    private fun vector(name: String, strokePath: String?, fillPath: String? = null): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        if (strokePath != null) {
            builder.addPath(
                pathData = PathParser().parsePathString(strokePath).toNodes(),
                stroke = SolidColor(Color.Black),
                strokeAlpha = 1f,
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Square,
                strokeLineJoin = StrokeJoin.Miter,
            )
        }
        if (fillPath != null) {
            builder.addPath(
                pathData = PathParser().parsePathString(fillPath).toNodes(),
                fill = SolidColor(Color.Black),
                fillAlpha = 1f,
            )
        }
        return builder.build()
    }

    // ---------------------------------------------------------------- 01..26
    val Chat: ImageVector by lazy {
        vector("ic_chat", "M3 4h18v13H8l-5 4V4zM7 9h10M7 13h6")
    }
    val Menu: ImageVector by lazy { vector("ic_menu", "M3 6h18M3 12h12M3 18h18") }
    /** Architectural chip / processor mark preserved for the header model-control action. */
    val ModelControl: ImageVector by lazy {
        vector("ic_model_control", "M4 4h16v16H4zM9 9h6v6H9zM12 2v2M12 20v2M2 12h2M20 12h2")
    }
    /** Recognizable 8-tooth architectural gear for Chat Settings and global Settings. */
    val Settings: ImageVector by lazy {
        vector(
            "ic_settings",
            "M19.01 10.89L22.02 10.77L22.02 13.23L19.01 13.11L18.56 14.72L17.74 16.17L19.96 18.22" +
                "L18.22 19.96L16.17 17.74L14.72 18.56L13.11 19.01L13.23 22.02L10.77 22.02L10.89 19.01" +
                "L9.28 18.56L7.83 17.74L5.78 19.96L4.04 18.22L6.26 16.17L5.44 14.72L4.99 13.11L1.98 13.23" +
                "L1.98 10.77L4.99 10.89L5.44 9.28L6.26 7.83L4.04 5.78L5.78 4.04L7.83 6.26L9.28 5.44" +
                "L10.89 4.99L10.77 1.98L13.23 1.98L13.11 4.99L14.72 5.44L16.17 6.26L18.22 4.04L19.96 5.78" +
                "L17.74 7.83L18.56 9.28ZM12 8.8a3.2 3.2 0 1 0 0 6.4a3.2 3.2 0 1 0 0-6.4z",
        )
    }
    val Send: ImageVector by lazy {
        vector("ic_send", null, "M13 2L5 13h6l-2 9 10-12h-6l0-8z")
    }
    val Stop: ImageVector by lazy { vector("ic_stop", null, "M6 6h12v12H6z") }
    val Mic: ImageVector by lazy {
        vector("ic_mic", "M9 3h6v10H9zM5 10v3a7 7 0 0 0 14 0v-3M12 20v2M8 22h8")
    }
    val Attach: ImageVector by lazy { vector("ic_attach", "M12 4v16M4 12h16") }
    val ModelHub: ImageVector by lazy {
        vector("ic_model_hub", "M12 3l9 5v8l-9 5-9-5V8zM12 12l9-4M12 12v9M12 12L3 8")
    }
    val ImageStudio: ImageVector by lazy {
        vector("ic_image_studio", "M3 4h18v16H3zM3 16l5-5 4 4 3-3 6 4M15 7h3v3h-3z")
    }
    val Vision: ImageVector by lazy {
        vector("ic_vision", "M2 12s4-6 10-6 10 6 10 6-4 6-10 6-10-6-10-6zM10 10h4v4h-4z")
    }
    val Cloud: ImageVector by lazy {
        vector("ic_cloud", "M6 18h12a4 4 0 0 0 1-7.8A6 6 0 0 0 7.2 9 4.5 4.5 0 0 0 6 18zM9 14l3-3 3 3")
    }
    val LocalAi: ImageVector by lazy {
        vector(
            "ic_local_ai",
            "M5 5h14v14H5zM9 9h6v6H9zM9 2v3M15 2v3M9 19v3M15 19v3M2 9h3M2 15h3M19 9h3M19 15h3",
        )
    }
    val Diagnostics: ImageVector by lazy {
        vector("ic_diagnostics", "M3 12h4l3-7 4 14 3-7h4")
    }
    val Search: ImageVector by lazy {
        vector("ic_search", "M10.5 4a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13zM15.5 15.5L21 21")
    }
    val Copy: ImageVector by lazy { vector("ic_copy", "M8 8h12v12H8zM4 16V4h12") }
    val Retry: ImageVector by lazy {
        vector(
            "ic_retry",
            "M4 12a8 8 0 0 1 14-5.3L20 9M20 4v5h-5M20 12a8 8 0 0 1-14 5.3L4 15",
        )
    }
    val Edit: ImageVector by lazy { vector("ic_edit", "M4 20h4l11-11-4-4L4 16v4zM13 7l4 4") }
    val Download: ImageVector by lazy { vector("ic_download", "M12 3v12M7 10l5 5 5-5M4 20h16") }
    val Delete: ImageVector by lazy {
        vector("ic_delete", "M4 6h16M9 6V4h6v2M6 6l1 14h10l1-14M10 10v6M14 10v6")
    }
    val Theme: ImageVector by lazy {
        vector("ic_theme", "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z", "M12 3v18a9 9 0 0 0 0-18z")
    }
    val Inspector: ImageVector by lazy {
        vector("ic_inspector", "M4 5h16v14H4zM8 9l3 3-3 3M13 15h4")
    }
    val Characters: ImageVector by lazy { vector("ic_characters", "M7 4h10v7H7zM4 20v-4h16v4") }
    val Lorebook: ImageVector by lazy { vector("ic_lorebook", "M4 4h7v16H4zM13 4h7v16h-7z") }
    val Tts: ImageVector by lazy {
        vector("ic_tts", "M4 9h4l5-4v14l-5-4H4zM16 9a4 4 0 0 1 0 6M19 6a8 8 0 0 1 0 12")
    }
    val Lock: ImageVector by lazy { vector("ic_lock", "M5 11h14v10H5zM8 11V7a4 4 0 0 1 8 0v4") }
    val Close: ImageVector by lazy { vector("ic_close", "M5 5l14 14M19 5L5 19") }

    // ------------------------------------------------------- extended actions
    val Back: ImageVector by lazy { vector("ic_back", "M15 5l-7 7 7 7") }
    val ChevronRight: ImageVector by lazy { vector("ic_chevron_right", "M9 5l7 7-7 7") }
    val ChevronDown: ImageVector by lazy { vector("ic_chevron_down", "M5 9l7 7 7-7") }
    val Import: ImageVector by lazy {
        vector("ic_import", "M12 3v11M8 10l4 4 4-4M4 17v3h16v-3")
    }
    val Save: ImageVector by lazy {
        vector("ic_save", "M5 4h11l3 3v13H5zM8 4v6h7V4M8 14h8v6H8z")
    }
    val Check: ImageVector by lazy { vector("ic_check", "M4 13l5 5L20 6") }
    val Warning: ImageVector by lazy { vector("ic_warning", "M12 3l9 17H3zM12 9v5M12 17v1") }
    val More: ImageVector by lazy {
        vector("ic_more", "M6 5h3v3H6zM6 11h3v3H6zM6 17h3v3H6z")
    }
    val Play: ImageVector by lazy { vector("ic_play", null, "M7 4l12 8-12 8z") }
    val Bolt: ImageVector by lazy {
        vector("ic_bolt", null, "M13 2L5 13h6l-2 9 10-12h-6l0-8z")
    }

    /** Every icon ID in the catalogue, for the IC01 showcase and audits. */
    val catalogue: List<Pair<String, ImageVector>> by lazy {
        listOf(
            "ic_chat" to Chat,
            "ic_menu" to Menu,
            "ic_settings" to Settings,
            "ic_send" to Send,
            "ic_stop" to Stop,
            "ic_mic" to Mic,
            "ic_attach" to Attach,
            "ic_model_hub" to ModelHub,
            "ic_image_studio" to ImageStudio,
            "ic_vision" to Vision,
            "ic_cloud" to Cloud,
            "ic_local_ai" to LocalAi,
            "ic_diagnostics" to Diagnostics,
            "ic_search" to Search,
            "ic_copy" to Copy,
            "ic_retry" to Retry,
            "ic_edit" to Edit,
            "ic_download" to Download,
            "ic_delete" to Delete,
            "ic_theme" to Theme,
            "ic_inspector" to Inspector,
            "ic_characters" to Characters,
            "ic_lorebook" to Lorebook,
            "ic_tts" to Tts,
            "ic_lock" to Lock,
            "ic_close" to Close,
        )
    }
}
