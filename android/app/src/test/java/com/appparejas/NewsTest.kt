package com.appparejas

import org.junit.Assert.*
import org.junit.Test

class NewsTest {
    private fun v(id: String, latest: Long) = Api.VaultSummary(id, null, "active", 2, 5, latest)
    private val day = 24L * 60 * 60 * 1000

    @Test fun avisaUnaVezYNuncaConLaAppAbierta() {
        assertTrue(News.tell(200, 100, visible = false))
        assertFalse("ya avisado", News.tell(200, 200, visible = false))
        assertFalse("se borró lo último", News.tell(150, 200, visible = false))
        assertFalse("nada nuevo", News.tell(0, 0, visible = false))
        assertFalse("con la app abierta", News.tell(200, 100, visible = true))
    }

    @Test fun laLlaveSeCambiaCadaSemana() {
        assertTrue(News.renew(null, 0, 10 * day))
        assertFalse(News.renew("k", 9 * day, 10 * day))
        assertTrue(News.renew("k", 2 * day, 10 * day))
        assertTrue("reloj atrasado", News.renew("k", 11 * day, 10 * day))
    }

    @Test fun marcaSoloLosGruposConAlgoNuevo() {
        val first = News.seen(emptyMap(), listOf(v("a", 100), v("b", 0)), null)
        assertEquals("la primera vez, todos al día", mapOf("a" to 100L, "b" to 0L), first)
        val now = listOf(v("a", 100), v("b", 300))
        assertFalse(News.fresh(now[0], first))
        assertTrue(News.fresh(now[1], first))
        assertEquals("en la lista no se da por visto", first, News.seen(first, now, null))
        val opened = News.seen(first, now, "b")
        assertFalse("al abrirlo, sí", News.fresh(now[1], opened))
        assertFalse("un grupo desconocido no sale marcado", News.fresh(v("c", 500), opened))
        assertEquals("se olvida un grupo que ya no está", setOf("a"), News.seen(opened, now.take(1), null).keys)
    }
}
