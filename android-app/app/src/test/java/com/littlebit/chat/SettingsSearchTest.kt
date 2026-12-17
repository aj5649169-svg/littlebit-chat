package com.littlebit.chat

import com.littlebit.chat.ui.SettingsSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The settings hub lists its focused sub-pages and searches them. */
class SettingsSearchTest {

    @Test
    fun `a blank query lists every sub-page`() {
        assertEquals(7, SettingsSearch.matching("").size)
        assertEquals(7, SettingsSearch.matching("   ").size)
        assertEquals(
            listOf("appearance", "model", "pocket", "prompt", "storage", "diagnostics", "privacy"),
            SettingsSearch.matching("").map { it.id },
        )
    }

    @Test
    fun `search finds the sub-page that owns a setting`() {
        assertEquals(listOf("appearance"), SettingsSearch.matching("accent").map { it.id })
        assertEquals(listOf("appearance"), SettingsSearch.matching("AMOLED").map { it.id })
        assertEquals(listOf("appearance"), SettingsSearch.matching("reduce").map { it.id })
        assertEquals(listOf("model"), SettingsSearch.matching("vulkan").map { it.id })
        assertEquals(listOf("model"), SettingsSearch.matching("cloud").map { it.id })
        assertEquals(listOf("model"), SettingsSearch.matching("API").map { it.id })
        assertEquals(listOf("model"), SettingsSearch.matching("endpoint").map { it.id })
        assertEquals(listOf("model"), SettingsSearch.matching("Vulkan Flash Attention").map { it.id })
        assertEquals(listOf("prompt"), SettingsSearch.matching("sampler").map { it.id })
        assertEquals(listOf("storage"), SettingsSearch.matching("backup").map { it.id })
        assertEquals(listOf("privacy"), SettingsSearch.matching("crash").map { it.id })
        assertEquals(listOf("pocket"), SettingsSearch.matching("pairing").map { it.id })
        assertEquals(listOf("pocket"), SettingsSearch.matching("worker budget").map { it.id })
    }

    @Test
    fun `search matches titles and summaries too`() {
        assertEquals(listOf("model", "diagnostics"), SettingsSearch.matching("Engine").map { it.id })
        assertEquals(listOf("model"), SettingsSearch.matching("Model & Engine").map { it.id })
        assertEquals(listOf("diagnostics"), SettingsSearch.matching("image-engine trace").map { it.id })
        assertTrue(SettingsSearch.matching("permissions").any { it.id == "privacy" })
    }

    @Test
    fun `a query with no match returns nothing`() {
        assertTrue(SettingsSearch.matching("nonsense-setting").isEmpty())
    }

    @Test
    fun `the default brand accent is warm amber`() {
        // Mint-green was the old first impression; amber is the flagship default.
        assertEquals("Amber", com.littlebit.chat.data.SettingsStore.DEFAULT_ACCENT)
    }

    @Test
    fun `the sub-page id resolves back to its title`() {
        assertEquals("Appearance & Motion", SettingsSearch.byId("appearance")?.title)
        assertNull(SettingsSearch.byId("missing"))
        assertNull(SettingsSearch.byId(null))
    }
}
