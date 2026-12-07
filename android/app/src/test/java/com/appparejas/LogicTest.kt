package com.appparejas

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    @Test fun graceSeconds() {
        assertEquals(60, Grace.seconds(true))
        assertEquals(0, Grace.seconds(false))
    }

    @Test fun graceSettingDefaultsOnAndPersists() {
        val kv = HashMap<String, Boolean>()
        val s = GraceSetting({ k, d -> kv[k] ?: d }, { k, v -> kv[k] = v })
        assertTrue(s.enabled)
        s.enabled = false
        assertFalse(GraceSetting({ k, d -> kv[k] ?: d }, { k, v -> kv[k] = v }).enabled)
    }

    @Test fun tileKinds() {
        assertEquals(TileKind.TAP, Labels.kind("pending", false, null))
        assertEquals(TileKind.WAITING, Labels.kind("pending", true, null))
        assertEquals(TileKind.DELETING, Labels.kind("shared", true, 130_000.0))
        assertEquals(TileKind.PHOTO, Labels.kind("shared", true, null))
    }

    @Test fun countdownNeverNegative() {
        assertEquals(0, Labels.remaining(1000.0, 5000))
        assertEquals(45, Labels.remaining(50_000.0, 5_000))
    }

    @Test fun endpoints() {
        assertEquals("/vault/items/a1?graceSeconds=60", Endpoints.deleteItem("a1", 60))
        assertEquals("/vault/items/a1/delete/cancel", Endpoints.cancelDeleteItem("a1"))
        assertEquals("/vault/clear", Endpoints.CLEAR)
        assertEquals("/vault/clear/cancel", Endpoints.CLEAR_CANCEL)
    }

    @Test fun parsesPendingDelete() {
        val o = JSONObject("""{"items":[
          {"id":"1","status":"shared","uploader":"u","mime":"image/jpeg","confirmedByMe":true,"confirmations":2,"deleteAt":99000,"deletedBy":"u2"},
          {"id":"2","status":"pending","uploader":"u","mime":"image/jpeg","confirmedByMe":false,"confirmations":1,"deleteAt":null,"deletedBy":null}]}""")
        val items = VaultParser.items(o)
        assertEquals(99000.0, items[0].deleteAt!!, 0.0)
        assertEquals("u2", items[0].deletedBy)
        assertNull(items[1].deleteAt)
        assertNull(items[1].deletedBy)
    }
}
