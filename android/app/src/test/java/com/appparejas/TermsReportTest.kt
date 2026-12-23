package com.appparejas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TermsReportTest {
    @Test fun terminos_se_piden_hasta_aceptar_la_version_vigente() {
        assertFalse(Terms.accepted(null))
        assertFalse(Terms.accepted("2025-01-01"))
        assertTrue(Terms.accepted(Terms.VERSION))
    }

    /** El servidor solo acepta la versión con forma de fecha (POST /me/terms). */
    @Test fun version_con_forma_de_fecha() = assertTrue(Regex("""\d{4}-\d{2}-\d{2}""").matches(Terms.VERSION))

    /** Los mismos motivos que REPORT_REASONS en backend/src/server.js. */
    @Test fun motivos_que_entiende_el_servidor() =
        assertEquals(setOf("minor", "consent", "harassment", "illegal", "other"), ReportReason.entries.map { it.key }.toSet())
}
