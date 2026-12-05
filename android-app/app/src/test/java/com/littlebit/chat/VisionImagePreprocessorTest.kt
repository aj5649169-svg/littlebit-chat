package com.littlebit.chat

import android.media.ExifInterface
import com.littlebit.chat.engine.vision.PreparedImage
import com.littlebit.chat.engine.vision.VisionImagePreprocessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The vision path's geometry is pure integer maths, so it is verified here
 * without a device. The decode/rotate calls need Android bitmaps and are left
 * to the instrumented acceptance pass.
 */
class VisionImagePreprocessorTest {

    @Test
    fun `sampling only ever halves the decoded edge above the cap`() {
        assertEquals(1, VisionImagePreprocessor.inSampleSize(896, 896))
        assertEquals(1, VisionImagePreprocessor.inSampleSize(1000, 500))
        assertEquals(2, VisionImagePreprocessor.inSampleSize(1792, 896))
        assertEquals(4, VisionImagePreprocessor.inSampleSize(3584, 2000))
        assertEquals(8, VisionImagePreprocessor.inSampleSize(7168, 4000))
        // A 4:3 phone photo: the long edge drives the factor.
        assertEquals(4, VisionImagePreprocessor.inSampleSize(4032, 3024))
        // Invalid inputs must not divide by zero or return 0.
        assertEquals(1, VisionImagePreprocessor.inSampleSize(0, 100))
        assertEquals(1, VisionImagePreprocessor.inSampleSize(100, -1))
        assertEquals(1, VisionImagePreprocessor.inSampleSize(100, 100, 0))
    }

    @Test
    fun `fitWithin caps the long edge and keeps the aspect ratio`() {
        assertEquals(400 to 300, VisionImagePreprocessor.fitWithin(400, 300, 896))
        assertEquals(896 to 896, VisionImagePreprocessor.fitWithin(896, 896, 896))
        assertEquals(896 to 672, VisionImagePreprocessor.fitWithin(4000, 3000, 896))
        assertEquals(896 to 504, VisionImagePreprocessor.fitWithin(1920, 1080, 896))
        // Portrait keeps its orientation.
        assertEquals(672 to 896, VisionImagePreprocessor.fitWithin(3000, 4000, 896))
        // A very wide panorama still gets a non-zero short edge.
        val (w, h) = VisionImagePreprocessor.fitWithin(40_000, 10, 896)
        assertEquals(896, w)
        assertEquals(1, h)
        assertTrue(w > 0 && h > 0)
    }

    @Test
    fun `exif rotation maps to clockwise degrees`() {
        assertEquals(0, VisionImagePreprocessor.rotationDegrees(ExifInterface.ORIENTATION_NORMAL))
        assertEquals(0, VisionImagePreprocessor.rotationDegrees(ExifInterface.ORIENTATION_UNDEFINED))
        assertEquals(90, VisionImagePreprocessor.rotationDegrees(ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(180, VisionImagePreprocessor.rotationDegrees(ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(270, VisionImagePreprocessor.rotationDegrees(ExifInterface.ORIENTATION_ROTATE_270))
        assertEquals(90, VisionImagePreprocessor.rotationDegrees(ExifInterface.ORIENTATION_TRANSPOSE))
        assertEquals(90, VisionImagePreprocessor.rotationDegrees(ExifInterface.ORIENTATION_TRANSVERSE))
    }

    @Test
    fun `only flip and transpose orientations are mirrored`() {
        assertFalse(VisionImagePreprocessor.isMirrored(ExifInterface.ORIENTATION_NORMAL))
        assertFalse(VisionImagePreprocessor.isMirrored(ExifInterface.ORIENTATION_ROTATE_90))
        assertFalse(VisionImagePreprocessor.isMirrored(ExifInterface.ORIENTATION_ROTATE_180))
        assertTrue(VisionImagePreprocessor.isMirrored(ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertTrue(VisionImagePreprocessor.isMirrored(ExifInterface.ORIENTATION_FLIP_VERTICAL))
        assertTrue(VisionImagePreprocessor.isMirrored(ExifInterface.ORIENTATION_TRANSPOSE))
        assertTrue(VisionImagePreprocessor.isMirrored(ExifInterface.ORIENTATION_TRANSVERSE))
    }

    @Test
    fun `right-angle orientations swap the axes before the cap`() {
        // A landscape photo shown through a 90-degree orientation is portrait on
        // screen; the 896 cap must therefore apply to the displayed height.
        val source = 4000 to 3000
        for (orientation in listOf(
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_TRANSVERSE,
            ExifInterface.ORIENTATION_ROTATE_270,
        )) {
            assertTrue(VisionImagePreprocessor.swapsAxes(orientation))
            val (w, h) = if (VisionImagePreprocessor.swapsAxes(orientation)) {
                source.second to source.first
            } else {
                source
            }
            assertEquals(672 to 896, VisionImagePreprocessor.fitWithin(w, h, 896))
        }
        for (orientation in listOf(
            ExifInterface.ORIENTATION_NORMAL,
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
            ExifInterface.ORIENTATION_ROTATE_180,
            ExifInterface.ORIENTATION_FLIP_VERTICAL,
        )) {
            assertFalse(VisionImagePreprocessor.swapsAxes(orientation))
            assertEquals(896 to 672, VisionImagePreprocessor.fitWithin(source.first, source.second, 896))
        }
    }

    @Test
    fun `prepared image exposes the exact rgb24 buffer libmtmd expects`() {
        val image = PreparedImage(ByteArray(4 * 3 * 3), width = 4, height = 3)
        assertEquals(12, image.pixelCount)
        assertEquals(36, image.rgb.size)
    }

    @Test
    fun `the pre-rotation size keeps the source aspect and yields the fitted display size`() {
        // 4:3 landscape: the stored bitmap is scaled to the fitted landscape size
        // and needs no rotation matrix at all.
        assertEquals(
            896 to 672,
            VisionImagePreprocessor.preRotationSize(4000, 3000, ExifInterface.ORIENTATION_NORMAL),
        )
        // A 90-degree display orientation: the pre-rotation frame stays landscape
        // (that is the bitmap's own aspect), and the rotation then produces the
        // fitted portrait size. This is the invariant the scale-before-rotate
        // order relies on to avoid a second full-size frame.
        val (preW, preH) = VisionImagePreprocessor.preRotationSize(
            4000, 3000, ExifInterface.ORIENTATION_ROTATE_90,
        )
        assertEquals(896 to 672, preW to preH)
        assertEquals(672 to 896, preH to preW)
        // Already inside the cap: nothing is scaled.
        assertEquals(
            400 to 300,
            VisionImagePreprocessor.preRotationSize(400, 300, ExifInterface.ORIENTATION_ROTATE_270),
        )
        // Portrait source, no rotation: capped on the long edge.
        assertEquals(
            672 to 896,
            VisionImagePreprocessor.preRotationSize(3000, 4000, ExifInterface.ORIENTATION_NORMAL),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a short rgb buffer is rejected before it reaches native code`() {
        PreparedImage(ByteArray(35), width = 4, height = 3)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a zero sized image is rejected`() {
        PreparedImage(ByteArray(0), width = 0, height = 3)
    }
}
