package com.appparejas

import org.junit.Assert.*
import org.junit.Test

class SendingTest {
    private val three = Sending("g", listOf("a", "b", "c"))

    @Test fun sendsOneByOne() {
        assertTrue(three.running); assertEquals(1, three.position); assertEquals(3, three.total)
        val s = three.after(UploadResult.OK)
        assertEquals(listOf("b", "c"), s.left); assertEquals(2, s.position); assertEquals(3, s.total)
        val end = s.after(UploadResult.OK).after(UploadResult.OK)
        assertFalse(end.running); assertEquals(3, end.sent); assertEquals(3, end.position); assertTrue(end.left.isEmpty())
    }

    @Test fun skipsOnlyTheBadPhoto() {
        val end = three.after(UploadResult.TOO_BIG).after(UploadResult.OK).after(UploadResult.UNREADABLE)
        assertFalse(end.running); assertNull(end.stopped); assertEquals(1, end.sent); assertEquals(2, end.skipped)
    }

    @Test fun stopsAndKeepsTheRest() {
        for (why in listOf(UploadResult.FAILED, UploadResult.TOO_MANY, UploadResult.GROUP_FULL, UploadResult.KEY_CHANGED)) {
            val s = three.after(UploadResult.OK).after(why)
            assertFalse(s.running); assertEquals(why, s.stopped); assertEquals(listOf("b", "c"), s.left)
        }
    }

    @Test fun retryTakesOnlyTheRest() {
        val s = three.after(UploadResult.OK).after(UploadResult.FAILED).resume()
        assertTrue(s.running); assertEquals(1, s.position); assertEquals(2, s.total)
    }

    @Test fun pickingMoreKeepsThePendingOnesFirstWithoutRepeating() {
        assertEquals(listOf("b", "c", "d"), three.after(UploadResult.OK).after(UploadResult.FAILED).resume(listOf("c", "d")).left)
    }

    @Test fun cancelKeepsTheOneInProgress() {
        val s = three.after(UploadResult.OK).cancel()
        assertEquals(listOf("b"), s.left); assertEquals(2, s.total)
        assertFalse(s.after(UploadResult.OK).running)
    }
}
