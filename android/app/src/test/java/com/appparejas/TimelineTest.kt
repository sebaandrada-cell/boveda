package com.appparejas

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Orden y fechas de la cuadrícula, y tamaños de las miniaturas. */
class TimelineTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private fun at(s: String) = java.time.LocalDateTime.parse(s).atZone(madrid).toInstant().toEpochMilli()
    private fun item(id: String, at: Long?) = Api.Item(id, "shared", "u", "image/jpeg", true, 1, createdAt = at)

    @Test fun newestFirstSplitByLocalDay() {
        val d = Timeline.days(listOf(item("a", at("2026-12-26T14:20")), item("b", at("2026-12-28T23:59")),
            item("c", at("2026-12-29T00:01")), item("d", at("2026-12-29T21:32"))), madrid)
        assertEquals(listOf(LocalDate.of(2026, 12, 29), LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 26)), d.map { it.date })
        assertEquals(listOf(listOf("d", "c"), listOf("b"), listOf("a")), d.map { x -> x.items.map { it.id } })
    }

    @Test fun sameInstantKeepsTheLastOneFirst() {
        assertEquals(listOf("b", "a"), Timeline.sorted(listOf(item("a", 5), item("b", 5))).map { it.id })
    }

    @Test fun olderServerWithoutDates() {
        val d = Timeline.days(listOf(item("a", null), item("b", null)), madrid)
        assertEquals(1, d.size); assertNull(d[0].date); assertEquals(listOf("b", "a"), d[0].items.map { it.id })
        assertTrue(Timeline.days(emptyList(), madrid).isEmpty())
    }

    @Test fun dayKinds() {
        val today = LocalDate.of(2027, 1, 1)
        assertEquals(DayKind.TODAY, Timeline.kind(today, today))
        assertEquals(DayKind.YESTERDAY, Timeline.kind(LocalDate.of(2026, 12, 31), today))
        assertEquals(DayKind.DATE, Timeline.kind(LocalDate.of(2026, 12, 30), today))
        assertEquals(DayKind.DATE, Timeline.kind(LocalDate.of(2027, 1, 2), today))   // reloj del móvil atrasado
    }

    @Test fun parsesDateAndThumb() {
        fun parse(extra: String) = VaultParser.items(JSONObject(
            """{"items":[{"id":"a","status":"shared","uploader":"u","mime":"image/jpeg","confirmedByMe":true,"confirmations":1$extra}]}"""))[0]
        assertEquals(1798495216000L, parse(""","createdAt":1798495216000,"hasThumb":true""").createdAt)
        assertTrue(parse(""","createdAt":1798495216000,"hasThumb":true""").hasThumb)
        assertNull(parse("").createdAt); assertFalse(parse("").hasThumb)
    }

    @Test fun thumbSizes() {
        assertEquals(400 to 533, Thumb.size(1536, 2048))
        assertEquals(533 to 400, Thumb.size(2048, 1536))
        assertEquals(300 to 200, Thumb.size(300, 200))      // no se agranda
        assertEquals(1600 to 160, Thumb.size(2048, 205))    // panorámica
        assertEquals(1600 to 1, Thumb.size(20000, 5))
        assertEquals(2, Thumb.sample(1536, 2048, 400)); assertEquals(4, Thumb.sample(1600, 2000, 400)); assertEquals(1, Thumb.sample(300, 300, 400))
    }

    @Test fun thumbEndpoint() { assertEquals("/vault/items/a1/thumb", Endpoints.thumb("a1")) }
}
