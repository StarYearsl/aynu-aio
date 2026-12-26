package com.aynuaio.www.api

import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class ElectricityApiTest {
    private fun json(raw: String) = JsonParser.parseString(raw).asJsonObject

    @Test fun flatRoomUsesSummaryAndLastSevenDays() = runBlocking {
        val room = json("""{"roomfullname":"宿舍","roomverify":"A","detaillist":[{"odd":23,"use":"9.7","price":0.51}]}""")
        val days = (1..8).joinToString(",") { """{"daydate":"2026-01-0$it","dayuse":$it}""" }
        val result = readBoundRooms(room) { key ->
            assertEquals("A", key)
            json("""{"modlist":[{"odd":"0","weekuselist":[$days]},{"odd":200}]}""")
        }.single()
        assertEquals("宿舍", result.room)
        assertEquals(0.0, result.remaining!!, 0.0)
        assertEquals(9.7, result.used!!, 0.0)
        assertEquals(0.51, result.price!!, 0.0)
        assertEquals(7, result.week.size)
        assertEquals("01-02", result.week.first().label)
        assertTrue(result.partial)
    }

    @Test fun onlyReturnedRoomsCanLoadAndMissingIsNotZero() = runBlocking {
        val list = json("""{"roomlist":[{"roomverify":"A"},{"roomverify":"B"},{"roomfullname":"无凭证"}]}""")
        val seen = mutableListOf<String>()
        val result = readBoundRooms(list) {
            seen.add(it)
            if (it == "A") error("offline")
            json("""{"modlist":[{"odd":"","weekuselist":[{"dayuse":null},{"dayuse":0}]}]}""")
        }
        assertEquals(listOf("A","B"), seen)
        assertTrue(result[0].detailsUnavailable)
        assertNull(result[1].remaining)
        assertEquals(listOf(null, 0.0), result[1].week.map { it.usage })
        assertTrue(result[2].detailsUnavailable)
    }

    @Test fun mismatchedRoomDetailIsDiscarded() = runBlocking {
        val result = readBoundRooms(json("""{"roomfullname":"宿舍","roomverify":"one"}""")) {
            json("""{"roomverify":"two","modlist":[{"odd":12}]}""")
        }.single()
        assertTrue(result.detailsUnavailable)
        assertNull(result.remaining)
    }

    @Test fun noRoomDoesNotFetchDetails() = runBlocking {
        val result = readBoundRooms(json("""{"roomlist":[]}""")) { throw AssertionError() }
        assertTrue(result.isEmpty())
    }

    @Test(expected = CancellationException::class)
    fun cancellationPropagates() {
        runBlocking {
            readBoundRooms(json("""{"roomfullname":"宿舍","roomverify":"A"}""")) { throw CancellationException() }
        }
    }

    // 使用离线合成报文验证与服务端既有格式的互操作，不访问真实学校或电费服务器。
    private fun crypt(mode: Int, key: String, bytes: ByteArray) =
        Cipher.getInstance("AES/ECB/PKCS5Padding").run {
            init(mode, SecretKeySpec(key.toByteArray(), "AES"))
            doFinal(bytes)
        }

    @Test fun requestContainsOnlyQueryParameters() {
        for (room in listOf(null, "room-A")) {
            val form = PowerEnvelope.encode("synthetic", room)
            val values = (0 until form.size).associate { form.name(it) to form.value(it) }
            val ts = values.getValue("timestamp")
            val key = (if (ts.toLong() % 2 == 1L) ts.take(6) else ts.takeLast(6)) + values.getValue("randomStr")
            val content = json(crypt(Cipher.DECRYPT_MODE, key, Base64.getDecoder().decode(values.getValue("jmData"))).decodeToString())
            val params = json(content["param"].asString)
            assertEquals(if (room == null) "getbindroom" else "h5_getstuindexpage", values["method"])
            assertEquals(values["method"], params["cmd"].asString)
            assertEquals("synthetic", params["account"].asString)
            assertEquals(room, params["roomverify"]?.asString)
            assertEquals(if (room == null) 3 else 4, params.size())
        }
    }

    private fun response(body: String): String {
        val payload = """{"result_":true,"body":$body}"""
        val bytes = crypt(Cipher.ENCRYPT_MODE, "123456ABCDEFGHIJ", payload.toByteArray())
        return """{"timestamp":"1234560000001","randomStr":"ABCDEFGHIJ","jmData":"${Base64.getEncoder().encodeToString(bytes)}"}"""
    }

    @Test fun acceptsObjectAndStringBodies() {
        val raw = """{"result":0,"roomlist":[]}"""
        assertEquals(json(raw), PowerEnvelope.decode(response(raw)))
        assertEquals(json(raw), PowerEnvelope.decode(response(com.google.gson.Gson().toJson(raw))))
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsServerError() {
        PowerEnvelope.decode(response("""{"result":99}"""))
    }
}
