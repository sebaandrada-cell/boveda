package com.appparejas

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NamesTest {
    @Test fun cleanTrimsAndLimits() {
        assertEquals("Ana", Names.clean("  Ana  "))
        assertEquals("Ana Maria", Names.clean("Ana   Maria"))
        assertEquals(40, Names.clean("x".repeat(100)).length)
        assertEquals("", Names.clean("   "))
    }

    @Test fun parsesMemberNames() {
        val o = JSONObject("""{"myName":"Ana","memberNames":[{"userId":"a","name":"Ana"},{"userId":"b","name":null}]}""")
        val m = VaultParser.memberNames(o)
        assertEquals(2, m.size)
        assertEquals("Ana", m[0].name); assertNull(m[1].name)
        assertEquals("Ana", VaultParser.myName(o))
    }

    @Test fun parsesOldServerWithoutNames() {
        val o = JSONObject("""{"members":["a","b"]}""")
        assertTrue(VaultParser.memberNames(o).isEmpty())
        assertNull(VaultParser.myName(o))
    }

    @Test fun headerListsNamesMarkingMe() {
        val ms = listOf(Api.Member("a", "Ana"), Api.Member("b", "Beto"))
        assertEquals("Ana (you), Beto", Names.header(ms, "a"))
    }

    @Test fun headerFallsBackForUnnamed() {
        val ms = listOf(Api.Member("a", "Ana"), Api.Member("b", null), Api.Member("c", null))
        assertEquals("Ana (you), Member 2, Member 3", Names.header(ms, "a"))
    }

    @Test fun headerEmptyWhenNoData() { assertEquals("", Names.header(emptyList(), "a")) }
}
