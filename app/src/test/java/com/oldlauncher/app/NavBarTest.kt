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

    @Test fun showsOnlyInAnotherAppWithAndroidsBarShowing() {
        assertTrue(NavBarRules.show(on = true, threeButtons = true, onHome = false, locked = false, androidBarShowing = true))
        assertFalse(NavBarRules.show(on = false, threeButtons = true, onHome = false, locked = false, androidBarShowing = true))
        assertFalse(NavBarRules.show(on = true, threeButtons = false, onHome = false, locked = false, androidBarShowing = true))
        assertFalse(NavBarRules.show(on = true, threeButtons = true, onHome = true, locked = false, androidBarShowing = true))
        assertFalse(NavBarRules.show(on = true, threeButtons = true, onHome = false, locked = true, androidBarShowing = true))
        assertFalse(NavBarRules.show(on = true, threeButtons = true, onHome = false, locked = false, androidBarShowing = false))
    }

    @Test fun seesAndroidsBarFromItsWindows() {
        val strip = Strip(0, 1488, 2560, 1600)
        // What the emulator's screen helper saw in Settings: the taskbar, the status bar and the app.
        val taskbar = Strip(0, 1488, 2560, 1600)
        val statusBar = Strip(0, 0, 2560, 48)
        assertTrue(NavBarRules.androidBarShowing(strip, listOf(taskbar, statusBar)))
        // And with an app filling the screen: only the "Viewing full screen" note at the top.
        assertFalse(NavBarRules.androidBarShowing(strip, listOf(Strip(680, 0, 1880, 475))))
        assertFalse(NavBarRules.androidBarShowing(strip, emptyList()))
        // A whole-screen window of Android's, such as the shade, isn't its bar.
        assertFalse(NavBarRules.androidBarShowing(strip, listOf(Strip(0, 0, 2560, 1600))))
    }

    @Test fun theSettingSurvivesSaving() {
        val on = Config(bigNavBar = true)
        assertEquals(on, Config.fromJson(on.toJson()))
        assertFalse(Config.fromJson("{}").bigNavBar)
    }
}
