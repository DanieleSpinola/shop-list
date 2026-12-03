package com.shoplist

import com.shoplist.data.ApiClient
import com.shoplist.data.ApiException
import com.shoplist.data.ListEvent
import com.shoplist.data.MemoryKeyValueStore
import com.shoplist.data.SessionExpiredException
import com.shoplist.data.SessionStore
import com.shoplist.data.parseListEvent
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DataLayerTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun session() = SessionStore(MemoryKeyValueStore()).apply {
        serverUrl = "http://server:8000"
        accessToken = "old-access"
        refreshToken = "old-refresh"
    }

    @Test
    fun refreshesOnceOn401AndRetries() = runTest {
        val seen = mutableListOf<String>()
        val engine = MockEngine { request ->
            val auth = request.headers[HttpHeaders.Authorization]
            seen += "${request.url.encodedPath} $auth"
            when (request.url.encodedPath) {
                "/auth/refresh" -> respond(
                    """{"access_token":"new-access","refresh_token":"new-refresh"}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                "/groups" -> if (auth == "Bearer new-access") {
                    respond("[]", HttpStatusCode.OK, jsonHeaders)
                } else {
                    respond("""{"detail":"Not authenticated"}""", HttpStatusCode.Unauthorized, jsonHeaders)
                }
                else -> error("unexpected ${request.url}")
            }
        }
        val session = session()
        val api = ApiClient(session, HttpClient(engine))

        assertEquals(emptyList(), api.groups())
        assertEquals(
            listOf("/groups Bearer old-access", "/auth/refresh null", "/groups Bearer new-access"),
            seen,
        )
        assertEquals("new-refresh", session.refreshToken)
    }

    @Test
    fun failedRefreshExpiresSession() = runTest {
        val engine = MockEngine {
            respond("""{"detail":"Invalid refresh token"}""", HttpStatusCode.Unauthorized, jsonHeaders)
        }
        val session = session()
        val api = ApiClient(session, HttpClient(engine))

        assertFailsWith<SessionExpiredException> { api.groups() }
        assertTrue(api.sessionExpired.value)
        assertNull(session.refreshToken)
    }

    @Test
    fun apiErrorsCarryServerDetail() = runTest {
        val engine = MockEngine {
            respond("""{"detail":"Only the group owner can delete the group"}""", HttpStatusCode.Forbidden, jsonHeaders)
        }
        val api = ApiClient(session(), HttpClient(engine))
        val e = assertFailsWith<ApiException> { api.deleteGroup("g1") }
        assertEquals(403, e.status)
        assertEquals("Only the group owner can delete the group", e.message)
    }

    @Test
    fun parsesValidationErrorDetail() {
        val body = """{"detail":[{"msg":"String should have at least 8 characters"},{"msg":"bad e-mail"}]}"""
        assertEquals("String should have at least 8 characters\nbad e-mail", ApiClient.parseDetail(body))
        assertNull(ApiClient.parseDetail("not json"))
    }

    @Test
    fun parsesSocketEvents() {
        val item = """{"id":"i1","list_id":"l1","name":"Milk","quantity":"2","note":null,
            "is_checked":false,"checked_by":null,"checked_at":null,"created_by":"u1",
            "created_at":"2026-12-03T10:00:00Z","updated_at":"2026-12-03T10:00:00Z"}"""
        val created = parseListEvent("""{"type":"item.created","list_id":"l1","data":$item}""")
        assertIs<ListEvent.ItemUpserted>(created)
        assertEquals("Milk", created.item.name)

        assertEquals(
            ListEvent.ItemDeleted("i1"),
            parseListEvent("""{"type":"item.deleted","list_id":"l1","data":{"id":"i1"}}"""),
        )
        assertEquals(
            ListEvent.ItemsCleared(listOf("a", "b")),
            parseListEvent("""{"type":"items.cleared","list_id":"l1","data":{"deleted_ids":["a","b"]}}"""),
        )
        assertEquals(
            ListEvent.Renamed("Food"),
            parseListEvent("""{"type":"list.updated","list_id":"l1","data":{"id":"l1","name":"Food"}}"""),
        )
        assertNull(parseListEvent("""{"type":"something.else","list_id":"l1","data":{}}"""))
        assertNull(parseListEvent("garbage"))
    }

    @Test
    fun socketUrlUsesWsScheme() {
        val api = ApiClient(session(), HttpClient(MockEngine { error("no calls") }))
        assertEquals("ws://server:8000/ws/lists/l1?token=t", api.listSocketUrl("l1", "t"))
        api.session.serverUrl = "https://shop.example.com/"
        assertEquals("wss://shop.example.com/ws/lists/l1?token=t", api.listSocketUrl("l1", "t"))
    }

    @Test
    fun normalizesServerUrl() {
        assertEquals("http://192.168.1.10:8000", SessionStore.normalizeServerUrl(" 192.168.1.10:8000/ "))
        assertEquals("https://x.y", SessionStore.normalizeServerUrl("https://x.y"))
    }

    @Test
    fun parsesInviteLinks() {
        assertEquals("ABCDEFGHJK", DeepLinks.parseInviteCode("shoplist://join/abcdefghjk"))
        assertEquals("ABC", DeepLinks.parseInviteCode("shoplist://join/ABC/?x=1"))
        assertNull(DeepLinks.parseInviteCode("https://example.com/join/ABC"))
        assertNull(DeepLinks.parseInviteCode("shoplist://join/"))
        assertNull(DeepLinks.parseInviteCode(null))
    }
}
