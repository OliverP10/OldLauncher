package com.oldlauncher.app

import com.oldlauncher.app.helper.HelperThinker
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperThinkerTest {
    private val models = listOf("first", "second", "third")

    @Test fun theFirstIsEnoughWhenItAnswers() = runBlocking {
        val asked = mutableListOf<String>()
        assertEquals("first", HelperThinker.firstAnswer(models, 2000, 500) { asked += it; it })
        assertEquals(listOf("first"), asked)
    }

    @Test fun theNextIsAskedWhenOneFailsOrIsSlow() = runBlocking {
        assertEquals("second", HelperThinker.firstAnswer(models, 2000, 500) { if (it == "first") null else it })
        assertEquals("second", HelperThinker.firstAnswer(models, 2000, 50) { if (it == "first") awaitCancellation() else it })
        // A slow one still counts if it gets there first.
        assertEquals("first", HelperThinker.firstAnswer(models, 2000, 50) { if (it == "first") { delay(100); it } else awaitCancellation() })
    }

    @Test fun sheIsNeverKeptWaitingForLong() = runBlocking {
        val start = System.currentTimeMillis()
        assertNull(HelperThinker.firstAnswer(models, 200, 50) { awaitCancellation() })
        assertTrue(System.currentTimeMillis() - start < 1500)
        assertNull(HelperThinker.firstAnswer(models, 2000, 50) { null })
    }
}
