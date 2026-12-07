package com.littlebit.chat

import com.littlebit.chat.pocket.POCKET_MAX_CONTEXT
import com.littlebit.chat.pocket.POCKET_MAX_TOKENS
import com.littlebit.chat.pocket.POCKET_MAX_WORKER_BUDGET
import com.littlebit.chat.pocket.POCKET_MAX_WORKERS
import com.littlebit.chat.pocket.POCKET_MIN_CONTEXT
import com.littlebit.chat.pocket.POCKET_MIN_WORKER_BUDGET
import org.junit.Assert.assertTrue
import org.junit.Test
import org.pocketstation.sdk.PocketStation
import org.pocketstation.sdk.SdkConfig

/**
 * Standard-only guard on the settings bands.
 *
 * The UI must never offer, and the controller must never clamp to, a value the
 * SDK rejects: a rejected `SdkConfig` or `loadModel(ctx = …)` surfaces as a
 * remote failure minutes later, not as a compile error. These assertions read
 * the shipped SDK constants, so an SDK upgrade that narrows a limit fails here
 * instead of on a phone.
 */
class PocketStationSdkBandTest {

    @Test
    fun `the worker budget band stays inside the sdk band`() {
        assertTrue(
            "budget floor $POCKET_MIN_WORKER_BUDGET below the SDK floor ${SdkConfig.MIN_BUDGET}",
            POCKET_MIN_WORKER_BUDGET >= SdkConfig.MIN_BUDGET,
        )
        assertTrue(
            "budget ceiling $POCKET_MAX_WORKER_BUDGET above the SDK ceiling ${SdkConfig.MAX_BUDGET}",
            POCKET_MAX_WORKER_BUDGET <= SdkConfig.MAX_BUDGET,
        )
        assertTrue(POCKET_MIN_WORKER_BUDGET < POCKET_MAX_WORKER_BUDGET)
    }

    @Test
    fun `context, token and worker caps never exceed the sdk limits`() {
        assertTrue(POCKET_MIN_CONTEXT > 0)
        assertTrue(POCKET_MAX_CONTEXT <= PocketStation.MAX_CONTEXT)
        assertTrue(POCKET_MAX_TOKENS <= PocketStation.MAX_TOKENS)
        assertTrue(POCKET_MAX_WORKERS <= PocketStation.MAX_WORKERS)
    }
}
