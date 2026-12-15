package com.github.andreyasadchy.xtra.ui.multiview

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout

/**
 * Root container for Multiview that lets the fragment observe down/up touches anywhere on screen
 * (for dismissing the floating toolbar when tapping outside) without consuming or blocking events.
 */
class MultiviewTouchRootLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var onDispatchTouchListener: ((MotionEvent) -> Unit)? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        onDispatchTouchListener?.invoke(ev)
        return super.dispatchTouchEvent(ev)
    }
}
