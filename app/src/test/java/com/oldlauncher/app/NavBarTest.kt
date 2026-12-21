package com.oldlauncher.app

import com.oldlauncher.app.helper.NavBarRules
import com.oldlauncher.app.helper.Strip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavBarTest {
    // As on the emulator's tablet: 2560 by 1600, with a 112 pixel bar, and 40 dp being 80 pixels.
    private val thinnest = 80

    @Test fun findsTheBarAlongTheBottom() {
        val strip = NavBarRules.strip(2560, 1600, 0, 0, 0, 112, thinnest)
        assertEquals(Strip(0, 1488, 2560, 1600), strip)
        assertTrue(strip!!.across)
        // Turned round, the bar is still along the bottom.
        assertEquals(Strip(0, 2448, 1600, 2560), NavBarRules.strip(1600, 2560, 0, 0, 0, 112, thinnest))
    }

    @Test fun findsTheBarDownASide() {
        val right = NavBarRules.strip(2400, 1080, 0, 0, 126, 0, thinnest)
        assertEquals(Strip(2274, 0, 2400, 1080), right)
        assertFalse(right!!.across)
        assertEquals(Strip(0, 0, 126, 1080), NavBarRules.strip(2400, 1080, 126, 0, 0, 0, thinnest))
    }

    @Test fun gestureNavigationsThinLineIsLeftAlone() {
        assertNull(NavBarRules.strip(2560, 1600, 0, 0, 0, 32, thinnest))
        assertNull(NavBarRules.strip(2560, 1600, 0, 0, 0, 0, thinnest))
    }

    @Test fun theSettingSurvivesSaving() {
        val on = Config(bigNavBar = true)
        assertEquals(on, Config.fromJson(on.toJson()))
        assertFalse(Config.fromJson("{}").bigNavBar)
    }
}
