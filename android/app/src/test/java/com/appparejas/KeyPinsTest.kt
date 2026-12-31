package com.appparejas

import org.junit.Assert.*
import org.junit.Test

class KeyPinsTest {
    private fun m(id: String, pub: String? = "pk-$id", hasKey: Boolean = true) = Api.MemberKey(id, pub, hasKey)

    @Test fun remembersTheFirstKeySeenAndNeverReplacesIt() {
        val first = KeyPins.learn(emptyMap(), listOf(m("me"), m("ana"), m("beto", pub = null)), "me")
        assertEquals(mapOf("ana" to "pk-ana"), first)   // ni la mía ni la de quien aún no tiene clave
        val later = KeyPins.learn(first, listOf(m("ana", pub = "otra"), m("beto")), "me")
        assertEquals(mapOf("ana" to "pk-ana", "beto" to "pk-beto"), later)
    }

    @Test fun flagsOnlyAKeyThatDiffersFromTheRememberedOne() {
        val pins = mapOf("ana" to "pk-ana", "beto" to "pk-beto")
        val members = listOf(m("me", pub = "cualquiera"), m("ana", pub = "otra"), m("beto"), m("nuevo"), m("sin", pub = null))
        assertEquals(listOf("ana"), KeyPins.changed(pins, members, "me"))
    }

    @Test fun saysWhoHoldsTheGroupKey() {
        assertEquals(KeyHolders.NOBODY, KeyHolders.of("me", listOf(m("me", hasKey = false), m("ana", hasKey = false))))
        assertEquals(KeyHolders.ONLY_ME, KeyHolders.of("me", listOf(m("me"), m("ana", hasKey = false))))
        assertEquals(KeyHolders.OTHERS, KeyHolders.of("me", listOf(m("me"), m("ana"))))
        assertEquals(KeyHolders.OTHERS, KeyHolders.of("me", listOf(m("me"))))      // a solas, salir ya avisa de que se borra
        assertEquals(KeyHolders.OTHERS, KeyHolders.of("me", emptyList()))          // sin red no se afirma nada
    }

    @Test fun nothingRememberedMeansNothingChanged() {
        assertTrue(KeyPins.changed(emptyMap(), listOf(m("ana"), m("beto")), "me").isEmpty())
    }
}
