package com.oldlauncher.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private val mary = Person("1", "Mary", "+441234567890", "a.jpg", Method.WHATSAPP_VIDEO)
    private val tom = Person("2", "Tom", "0123")
    private val news = WebLink("3", "News", "https://bbc.co.uk/news?a=1&b=2", "b.jpg", "c.png")
    private val clock = Widget("widget:7", 7, 4, 2)
    private val live = WidgetButton("9", 8, "Talk", ButtonRef("live_button", "Live"), 356, 172, "d.png")
    private val unnamed = WidgetButton("10", 11, "Lamp", ButtonRef(null, "Lamp"), 172, 172)

    @Test fun ringerGoesBackAfterACallUnlessItWasChanged() {
        assertTrue(ringerGoesBack(before = 2, current = 7, max = 7))
        assertFalse(ringerGoesBack(before = 2, current = 4, max = 7))
        assertFalse(ringerGoesBack(before = 7, current = 7, max = 7))
        assertFalse(ringerGoesBack(before = null, current = 7, max = 7))
    }

    @Test fun everyVolumeGoesToTheSameShare() {
        assertEquals(7, sameShare(15, 15, 7))
        assertEquals(3, sameShare(7, 15, 7))
        assertEquals(5, sameShare(15, 15, 5))
        // Never silent, however few steps the other one has.
        assertEquals(1, sameShare(1, 15, 5))
        assertEquals(1, sameShare(0, 15, 7))
    }

    @Test fun everyVoiceHasAnSosRecording() {
        assertEquals(HELPER_VOICES.map { it.first }.toSet(), SosSound.RECORDINGS.keys)
    }

    @Test fun callsAreLoudUntilTurnedOff() {
        assertTrue(Config.fromJson("{}").loudCalls)
        assertFalse(Config.fromJson("""{"loudCalls":false}""").loudCalls)
    }

    @Test fun configSurvivesSaving() {
        val config = Config(
            items = listOf(mary, AppLink("a/b"), news, clock, Controls(place = ControlsPlace.TOP, columns = 3, rows = 2), tom,
                live, AllApps, unnamed, MediaButtons(columns = 4, rows = 2),
            ),
            hiddenPackages = setOf("x"),
            sosPersonId = "1", sosMethod = Method.WHATSAPP_MESSAGE, sosMessage = "Help \"now\"\n",
            sosAutoSend = true,
            batteryThreshold = 30, textScale = 1.4f, iconScale = 1.25f, dark = true, lowestBrightness = 3, lowestVolume = 40,
            loudCalls = false,
        )
        assertEquals(config, Config.fromJson(config.toJson()))
        assertEquals(Config(), Config.fromJson(Config().toJson()))
        assertEquals(Config(), Config.fromJson("{}"))
    }

    @Test fun firstVersionLayoutIsKept() {
        val old = """{"contacts":[{"id":"2","name":"Tom","number":"0123"}],"homeApps":["a/b"],
            "showAllApps":true,"sosCallId":"2","sosTextIds":["2"],"dark":true}"""
        val config = Config.fromJson(old)
        assertEquals(listOf(tom, AppLink("a/b")), config.items)
        assertEquals(tom, config.sosPerson)
        assertEquals(Method.PHONE, config.sosMethod)
        assertTrue(config.dark)
        assertFalse(config.showAllApps)
    }

    @Test fun allAppsStaysAtTheEndUntilItIsMoved() {
        // From when it was a setting.
        val old = Config.fromJson("""{"items":[{"type":"app","id":"a/b"}],"showAllApps":true}""")
        assertEquals(listOf(AppLink("a/b"), AllApps), old.items)
        assertEquals(old, Config.fromJson(old.toJson()))
        val off = Config.fromJson("""{"items":[{"type":"app","id":"a/b"}],"showAllApps":false}""")
        assertEquals(listOf(AppLink("a/b")), off.items)
        // New things go before it, as they always have, but not once it has been moved.
        assertEquals(listOf(AppLink("a/b"), mary, AllApps), old.with(mary).items)
        val moved = old.withMoved(AllApps.id, "a/b")
        assertEquals(listOf(AllApps, AppLink("a/b"), mary), moved.with(mary).items)
        assertFalse(old.without(AllApps.id).showAllApps)
        assertFalse(Config.fromJson(old.without(AllApps.id).toJson()).showAllApps)
    }

    @Test fun playButtonGoesByWhatWasPressedUntilAndroidCatchesUp() {
        val stillCounted = NowPlaying(playing = true, title = "Moon River")
        val paused = Pressed(play = false, at = 1000)
        assertEquals(stillCounted.copy(playing = false), paused.over(stillCounted, 3000))
        // Paused for real by then, or something else has started.
        assertEquals(stillCounted, paused.over(stillCounted, 6000))
    }

    @Test fun theMediaTileSaysWhenNothingIsPlaying() {
        assertEquals("Moon River" to "Andy Williams", NowPlaying(true, "Moon River", "Andy Williams", open = true).words)
        assertEquals("Moon River" to "Paused", NowPlaying(false, "Moon River", "Andy Williams", open = true).words)
        assertEquals("Nothing playing" to "Last: Moon River", NowPlaying(false, "Moon River").words)
        assertEquals("Nothing playing" to null, NowPlaying(false).words)
        assertEquals("Playing" to null, NowPlaying(true).words)
    }

    @Test fun removingAPersonRemovesThemFromSos() {
        val config = Config(listOf(mary, tom), sosPersonId = "1")
        assertEquals(mary, config.sosPerson)
        assertNull(config.without("1").sosPerson)
        assertEquals(mary, config.without("2").sosPerson)
    }

    @Test fun editingKeepsAnItemsPlace() {
        val config = Config(listOf(mary, tom)).with(mary.copy(name = "Mum"))
        assertEquals(listOf("Mum", "Tom"), config.people.map { it.name })
    }

    @Test fun movingStopsAtTheEnds() {
        val list = listOf(1, 2, 3)
        assertEquals(listOf(2, 1, 3), list.moved(0, 1))
        assertEquals(listOf(1, 3, 2), list.moved(2, -1))
        assertSame(list, list.moved(0, -1))
        assertSame(list, list.moved(2, 1))
    }

    @Test fun tilesFillTheSpaceBesideAWidget() {
        val one = Span(1, 1)
        val cells = placeInGrid(listOf(one, Span(2, 2), one, one, one), columns = 4)
        assertEquals(listOf(0 to 0, 1 to 0, 3 to 0, 0 to 1, 3 to 1), cells.map { it.column to it.row })
    }

    @Test fun pinnedItemsKeepTheirCorners() {
        val one = Span(1, 1)
        // B A C P    A is pinned top left and P top right, though both come later in the order. A second item
        // D E . .    pinned left would go beside A.
        val spans = listOf(one, one, one, one, one, one)
        val pins = listOf(null, Corner.LEFT, null, null, Corner.RIGHT, null)
        val cells = placeInGrid(spans, columns = 4, pins = pins)
        assertEquals(listOf(1 to 0, 0 to 0, 2 to 0, 0 to 1, 3 to 0, 1 to 1), cells.map { it.column to it.row })
        // A wide widget pinned right takes the right-hand end of the top row.
        val wide = placeInGrid(listOf(one, Span(2, 2)), columns = 4, pins = listOf(null, Corner.RIGHT))
        assertEquals(Cell(2, 0, Span(2, 2)), wide[1])
        assertEquals(0 to 0, wide[0].column to wide[0].row)
    }

    @Test fun moveButtonsNeverTakeAPinnedPlace() {
        val one = Span(1, 1)
        val pins = listOf(Corner.LEFT, null, null)
        assertNull(nextMove(listOf(one, one, one), columns = 3, index = 1, direction = -1, pins = pins))
        assertEquals(2, nextMove(listOf(one, one, one), columns = 3, index = 1, direction = 1, pins = pins))
    }

    @Test fun pinsAreSavedAndDroppedWithTheirItem() {
        val config = Config(listOf(mary, tom)).pinned("1", Corner.RIGHT).pinned("2", Corner.LEFT).pinned("2", null)
        assertEquals(mapOf("1" to Corner.RIGHT), config.pins)
        assertEquals(config, Config.fromJson(config.toJson()))
        assertEquals(emptyMap<String, Corner>(), config.without("1").pins)
    }

    @Test fun wideWidgetsAreNarrowedToFit() {
        val cells = placeInGrid(listOf(Span(1, 1), Span(6, 1), Span(1, 1)), columns = 2)
        assertEquals(Cell(0, 1, Span(2, 1)), cells[1])
        assertEquals(1 to 0, cells[2].column to cells[2].row)
    }

    @Test fun draggingPutsAnItemWhereItIsHeld() {
        val one = Span(1, 1)
        // A B W W
        // C D W W
        val cells = placeInGrid(listOf(one, one, Span(2, 2), one, one), columns = 4)
        assertEquals(2, dropIndex(cells, dragged = 0, column = 3, row = 1))
        assertEquals(0, dropIndex(cells, dragged = 2, column = 0, row = 0))
        assertNull(dropIndex(cells, dragged = 2, column = 2, row = 1))
        assertEquals(4, dropIndex(cells, dragged = 0, column = 0, row = 5))
        assertNull(dropIndex(cells, dragged = 4, column = 0, row = 5))
    }

    @Test fun moveButtonsSkipSwapsThatChangeNothing() {
        val one = Span(1, 1)
        // A B C   The widget comes before C in the order, but C is moved up into the gap.
        // W W
        val spans = listOf(one, one, Span(2, 1), one)
        assertEquals(1, nextMove(spans, columns = 3, index = 3, direction = -1))
        assertNull(nextMove(spans, columns = 3, index = 3, direction = 1))
        assertNull(nextMove(spans, columns = 3, index = -1, direction = 1))
        assertEquals(1, nextMove(listOf(one, one), columns = 2, index = 0, direction = 1))
    }

    @Test fun movingOneItemToAnothersPlace() {
        val config = Config(listOf(mary, news, tom))
        assertEquals(listOf(news, tom, mary), config.withMoved("1", "2").items)
        assertEquals(listOf(tom, mary, news), config.withMoved("2", "1").items)
        assertEquals(config, config.withMoved("1", "gone"))
    }

    @Test fun volumeNeverGoesSilent() {
        assertEquals(2, volumeStep(15))
        assertEquals(13, quieter(15, 15))
        assertEquals(2, quieter(3, 15))
        assertNull(quieter(2, 15))
        assertNull(quieter(0, 15))
        assertEquals(2, louder(0, 15))
        assertEquals(15, louder(14, 15))
        assertNull(louder(15, 15))
        assertEquals(1, volumeStep(7))
    }

    @Test fun volumeStopsAtTheChosenLowest() {
        assertEquals(6, quietest(15, 40))
        assertEquals(6, quieter(8, 15, 40))
        assertNull(quieter(6, 15, 40))
        assertEquals(6, louder(1, 15, 40)) // From below it, straight up to it.
        assertEquals(10, louder(8, 15, 40))
        assertEquals(2, quietest(15, 0))
    }

    @Test fun brightnessStepsRoundTrip() {
        for (level in 0..BRIGHTNESS_LEVELS) assertEquals(level, brightnessLevel(brightnessValue(level)))
        assertEquals(255, brightnessValue(BRIGHTNESS_LEVELS))
        assertTrue(brightnessValue(1) < brightnessValue(2) - 1)
        assertEquals(0, brightnessLevel(0))
        assertEquals(BRIGHTNESS_LEVELS, brightnessLevel(255))
    }

    @Test fun controlsGoAcrossThePage() {
        val cells = placeInGrid(listOf(Span(1, 1), Span(1, 1), Span(1, 1), Span(Int.MAX_VALUE, 1), Span(1, 1)), 3)
        assertEquals(Cell(0, 1, Span(3, 1)), cells[3])
        assertEquals(Cell(0, 2, Span(1, 1)), cells[4])
    }

    @Test fun controlsSavedBeforeTheyHadASizeGoAcrossThePage() {
        val config = Config.fromJson("""{"items":[{"id":"controls","type":"controls"}]}""")
        assertEquals(listOf(Controls()), config.items)
        assertEquals(FULL_WIDTH, (config.items[0] as Controls).columns)
    }

    @Test fun siteIconsBiggestFirstThenTheUsualPlace() {
        val html = """
            <link rel="stylesheet" href="/a.css">
            <link rel="icon" href="/small.png" sizes="16x16">
            <LINK REL='apple-touch-icon' HREF='https://cdn.example.com/apple.png'>
            <link href="img/big.png?v=1&amp;x=2" rel="icon" sizes="192x192">
            <link rel="icon" type="image/svg+xml" href="/logo.svg">
            <link rel="shortcut icon" href="data:image/png;base64,AAAA">
        """
        assertEquals(
            listOf(
                "https://example.com/news/img/big.png?v=1&x=2",
                "https://cdn.example.com/apple.png",
                "https://example.com/small.png",
                "https://example.com/favicon.ico",
            ),
            iconAddresses(html, "https://example.com/news/today"),
        )
        assertEquals(listOf("https://example.com/favicon.ico"), iconAddresses("", "https://example.com"))
    }

    @Test fun webAddressesAreCompleted() {
        assertEquals("https://bbc.co.uk/news", cleanUrl(" bbc.co.uk/news "))
        assertEquals("http://example.com", cleanUrl("http://example.com"))
        assertEquals("https://example.com?q=a", cleanUrl("example.com?q=a"))
        listOf("", "hello", "two words.com", "ftp://example.com", "file:///etc/hosts").forEach { assertNull(it, cleanUrl(it)) }
        assertEquals("https://a.com/b?c", urlIn("\"A quote\"\n https://a.com/b?c"))
        assertNull(urlIn("just some text"))
    }

    @Test fun sosTriesTheChosenWayFirstThenTheRest() {
        assertEquals(
            listOf(Method.WHATSAPP_MESSAGE, Method.WHATSAPP_CALL, Method.PHONE), sosOrder(Method.WHATSAPP_MESSAGE),
        )
        assertEquals(Method.WHATSAPP_VIDEO, sosOrder(Method.WHATSAPP_VIDEO).first())
    }

    @Test fun onceTheSosMessageIsSentOnlyCallsAreTried() {
        assertEquals(listOf(Method.WHATSAPP_CALL, Method.PHONE), sosOrder(Method.WHATSAPP_CALL, messageSent = true))
        assertEquals(listOf(Method.WHATSAPP_CALL, Method.PHONE), sosOrder(Method.WHATSAPP_MESSAGE, messageSent = true))
    }

    @Test fun theHelperOnlyPressesInTheRightPersonsChat() {
        val mary = WhatsAppHelper.Chat("447700900123", listOf("Mary", "Mum"), "Mary")
        assertTrue(mary.matches("+44 7700 900123"))
        assertTrue(mary.matches("07700 900123"))
        assertFalse(mary.matches("+1 7700 900123"))
        assertFalse(mary.matches("900123"))
        assertFalse(mary.matches("Call me on +44 7700 900123"))
        assertTrue(mary.matches("mum"))
        assertTrue(mary.matches(" ~Mary "))
        assertFalse(mary.matches("Tom"))
        assertFalse(mary.matches("+44 7700 900456"))
        assertFalse(mary.matches("Mary Smith"))
    }

    @Test fun numbersAreCleaned() = assertEquals("+441234567890", cleanNumber(" +44 (1234) 567-890"))

    @Test fun batteryAlerts() {
        fun at(percent: Int, charging: Boolean = false) = batteryAlert(BatteryInfo(percent, charging), 20)
        assertEquals(BatteryAlert.NONE, at(21))
        assertEquals(BatteryAlert.LOW, at(20))
        assertEquals(BatteryAlert.LOW, at(11))
        assertEquals(BatteryAlert.CRITICAL, at(10))
        assertEquals(BatteryAlert.NONE, at(5, charging = true))
    }

    @Test fun widgetButtonsAreOnlyFoundByTheirName() {
        val wanted = ButtonRef("live", "Live")
        val search = ButtonRef("search", "Search")
        // Found by its name, even when its words and place have changed.
        assertEquals(1, matchButton(listOf(search, ButtonRef("live", "Talk now")), wanted))
        // Two with that name: the one with the same words, otherwise the first.
        assertEquals(2, matchButton(listOf(search, ButtonRef("live", "Search"), ButtonRef("live", "Live")), wanted))
        assertEquals(1, matchButton(listOf(search, ButtonRef("live", "A")), wanted))
        // Renamed by the widget's app: nothing, even if another button now has its words.
        assertNull(matchButton(listOf(search, ButtonRef("talk", "Live"), ButtonRef(null, "Live")), wanted))
        // A button without a name is found by its words alone, and never by a named button's words.
        val bare = ButtonRef(null, "Lamp")
        assertEquals(1, matchButton(listOf(ButtonRef("lamp", "Lamp"), ButtonRef(null, "Lamp")), bare))
        assertNull(matchButton(listOf(ButtonRef(null, "Light")), bare))
        assertNull(matchButton(emptyList(), wanted))
        assertFalse(ButtonRef(null, null).canBeFound)
    }
}
