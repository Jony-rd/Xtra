package com.github.andreyasadchy.xtra.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSwipeControlsTest {

    @Test
    fun yieldsWindowBrightnessOverrideOnlyWhenSystemBrightnessChanges() {
        assertFalse(shouldYieldWindowBrightnessOnSystemChange(120, 120))
        assertTrue(shouldYieldWindowBrightnessOnSystemChange(120, 80))
        assertTrue(shouldYieldWindowBrightnessOnSystemChange(null, 80))
        assertTrue(shouldYieldWindowBrightnessOnSystemChange(120, null))
    }
}
