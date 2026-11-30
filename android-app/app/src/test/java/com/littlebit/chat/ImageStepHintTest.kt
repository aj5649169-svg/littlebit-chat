package com.littlebit.chat

import com.littlebit.chat.studio.ImageStepHint
import org.junit.Assert.*
import org.junit.Test

class ImageStepHintTest {

    @Test fun standardSd15AtOneOrTwoStepsShowsHint() {
        assertEquals(
            ImageStepHint.HINT,
            ImageStepHint.forModel("stable-diffusion-v1-5-inpainting", steps = 1),
        )
        assertEquals(
            ImageStepHint.HINT,
            ImageStepHint.forModel("stable-diffusion-v1-5-inpainting", steps = 2),
        )
    }

    @Test fun standardSd15AtFifteenStepsShowsNothing() {
        assertNull(ImageStepHint.forModel("stable-diffusion-v1-5-inpainting", steps = 15))
    }

    @Test fun turboAndLcmNeverShowTheHint() {
        assertNull(ImageStepHint.forModel("sd-turbo", steps = 2))
        assertNull(ImageStepHint.forModel("sdxl-lcm", steps = 1))
        assertNull(ImageStepHint.forModel("", steps = 1))
    }
}
