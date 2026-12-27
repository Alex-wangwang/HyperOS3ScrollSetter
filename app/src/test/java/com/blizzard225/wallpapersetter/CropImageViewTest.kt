package com.blizzard225.wallpapersetter

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import androidx.core.graphics.createBitmap
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35, 36])
class CropImageViewTest {
    private val initialCrop = RectF(0.25f, 0.25f, 0.75f, 0.75f)
    private val view = CropImageView(RuntimeEnvironment.getApplication()).apply {
        setImageBitmap(createBitmap(512, 512))
        setCropRectFractions(initialCrop)
        layout(0, 0, 512, 512)
        draw(Canvas(createBitmap(512, 512)))
    }

    private fun touch(action: Int, x: Float, y: Float = 256f) {
        val event = MotionEvent.obtain(0, 0, action, x, y, 0)
        try {
            view.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test fun tapClicksOnceWithoutEditingAndCancelDoesNotClick() {
        var clicks = 0
        view.setOnClickListener { clicks++ }
        touch(MotionEvent.ACTION_DOWN, 256f)
        touch(MotionEvent.ACTION_MOVE, 257f)
        touch(MotionEvent.ACTION_UP, 257f)
        assertEquals(1, clicks)
        touch(MotionEvent.ACTION_DOWN, 256f)
        touch(MotionEvent.ACTION_CANCEL, 256f)
        assertEquals(1, clicks)
        assertEquals(initialCrop, view.getCropRectFractions())
        assertEquals(0, view.cropEditVersion)
    }

    @Test fun dragAndResizeUpdateCropWithoutClicking() {
        var clicks = 0
        view.setOnClickListener { clicks++ }
        touch(MotionEvent.ACTION_DOWN, 256f)
        touch(MotionEvent.ACTION_MOVE, 320f)
        touch(MotionEvent.ACTION_UP, 320f)
        assertEquals(RectF(0.375f, 0.25f, 0.875f, 0.75f), view.getCropRectFractions())
        touch(MotionEvent.ACTION_DOWN, 192f)
        touch(MotionEvent.ACTION_MOVE, 128f)
        touch(MotionEvent.ACTION_UP, 128f)
        assertEquals(RectF(0.25f, 0.25f, 0.875f, 0.75f), view.getCropRectFractions())
        assertEquals(0, clicks)
    }

    @Test fun previewWithoutClickActionStillAllowsOnePixelEdits() {
        touch(MotionEvent.ACTION_DOWN, 256f)
        touch(MotionEvent.ACTION_MOVE, 257f)
        touch(MotionEvent.ACTION_UP, 257f)
        assertEquals(129f / 512f, view.getCropRectFractions()!!.left, 0f)
    }
}
