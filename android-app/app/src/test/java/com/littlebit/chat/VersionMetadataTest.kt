package com.littlebit.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * REL-01: the build that an owner installs must name itself. v3.0.0 shipped
 * with versionName "1.0" and no revision, so a crash report or an APK on disk
 * could not be tied back to the branch state that produced it.
 *
 * This asserts the Gradle values directly: a unit test is the only place in CI
 * that can read BuildConfig without a device.
 */
class VersionMetadataTest {

    @Test
    fun `version code and name identify the repair release`() {
        assertEquals(320, BuildConfig.VERSION_CODE)
        assertEquals("3.2.0", BuildConfig.VERSION_NAME)
    }

    @Test
    fun `source commit is always populated`() {
        // "local" on a developer machine, the 12-character revision in CI.
        assertTrue(BuildConfig.SOURCE_COMMIT.isNotBlank())
        assertTrue(BuildConfig.SOURCE_COMMIT.length <= 12)
    }
}
