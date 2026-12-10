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
    private val news = WebLink("3", "News", "https://bbc.co.uk/news?a=1&b=2", "b.jpg")
    private val clock = Widget("widget:7", 7, 4, 2)

    @Test fun configSurvivesSaving() {
        val config = Config(
            items = listOf(mary, AppLink("a/b"), news, clock, Controls(), tom), hiddenPackages = setOf("x"),
            showAllApps = true, sosPersonId = "1", sosMethod = Method.WHATSAPP_MESSAGE, sosMessage = "Help \"now\"\n",
            batteryThreshold = 30, textScale = 1.4f, iconScale = 1.25f, dark = true,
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

    @Test fun numbersAreCleaned() = assertEquals("+441234567890", cleanNumber(" +44 (1234) 567-890"))

    @Test fun batteryAlerts() {
        fun at(percent: Int, charging: Boolean = false) = batteryAlert(BatteryInfo(percent, charging), 20)
        assertEquals(BatteryAlert.NONE, at(21))
        assertEquals(BatteryAlert.LOW, at(20))
        assertEquals(BatteryAlert.LOW, at(11))
        assertEquals(BatteryAlert.CRITICAL, at(10))
        assertEquals(BatteryAlert.NONE, at(5, charging = true))
    }
}
