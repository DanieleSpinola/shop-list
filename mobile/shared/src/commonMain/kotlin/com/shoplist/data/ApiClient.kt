package com.shoplist.data

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Error returned by the API. [message] is the server's `detail` when it sent one. */
class ApiException(val status: Int, override val message: String) : Exception(message)

/** The refresh token is no longer valid: the user has to sign in again. */
class SessionExpiredException : Exception("Session expired")

val AppJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = false
}

/**
 * Typed client for the Shopping List API.
 *
 * Access tokens are short-lived; on a 401 the client refreshes once (serialized by a mutex so
 * concurrent calls share one refresh) and retries. If the refresh fails, [sessionExpired]
 * becomes true and the UI returns to the sign-in screen.
 */
class ApiClient(
    val session: SessionStore,
    engineClient: HttpClient? = null,
) {
    private val base: HttpClient = engineClient ?: HttpClient()

    /** Separate client for long-lived WebSockets: no request timeout. */
    val wsHttp: HttpClient = base.config { install(WebSockets) }

    val http: HttpClient = base.config {
        install(ContentNegotiation) { json(AppJson) }
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000
            connectTimeoutMillis = 10_000
        }
        expectSuccess = false
    }

    private val refreshMutex = Mutex()
    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired.asStateFlow()

    val currentUser: User?
        get() = session.userJson?.let { runCatching { AppJson.decodeFromString(User.serializer(), it) }.getOrNull() }

    val isLoggedIn: Boolean get() = session.refreshToken != null

    private fun url(path: String) = session.serverUrl + path

    // ---------- plumbing ----------
    private suspend fun send(
        method: HttpMethod,
        path: String,
        token: String?,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse = http.request(url(path)) {
        this.method = method
        token?.let { bearerAuth(it) }
        configure()
    }

    private suspend fun authed(
        method: HttpMethod,
        path: String,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse {
        val token = session.accessToken ?: refreshTokens()
        val first = send(method, path, token, configure)
        if (first.status != HttpStatusCode.Unauthorized) return first.ensureOk()
        val fresh = refreshTokens(staleToken = token)
        return send(method, path, fresh, configure).also {
            if (it.status == HttpStatusCode.Unauthorized) expire()
        }.ensureOk()
    }

    /** Returns a valid access token, refreshing if [staleToken] is still the current one. */
    suspend fun refreshTokens(staleToken: String? = null): String = refreshMutex.withLock {
        val current = session.accessToken
        if (current != null && current != staleToken) current // someone else already refreshed
        else doRefresh()
    }

    private suspend fun doRefresh(): String {
        val refresh = session.refreshToken ?: expire()
        val res = send(HttpMethod.Post, "/auth/refresh", null) { jsonBody(RefreshRequest(refresh)) }
        if (res.status == HttpStatusCode.Unauthorized) expire()
        val pair = res.ensureOk().body<TokenPair>()
        session.accessToken = pair.accessToken
        session.refreshToken = pair.refreshToken
        return pair.accessToken
    }

    private fun expire(): Nothing {
        session.clearSession()
        _sessionExpired.value = true
        throw SessionExpiredException()
    }

    private suspend fun HttpResponse.ensureOk(): HttpResponse {
        if (status.isSuccess()) return this
        throw ApiException(status.value, parseDetail(bodyAsText()) ?: status.description)
    }

    private suspend inline fun <reified T> get(path: String): T = authed(HttpMethod.Get, path).body()

    private suspend inline fun <reified T> post(path: String): T = authed(HttpMethod.Post, path).body()

    private suspend inline fun <reified T, reified B : Any> post(path: String, body: B): T =
        authed(HttpMethod.Post, path) { jsonBody(body) }.body()

    private suspend inline fun <reified T, reified B : Any> patch(path: String, body: B): T =
        authed(HttpMethod.Patch, path) { jsonBody(body) }.body()

    private suspend inline fun <reified T, reified B : Any> put(path: String, body: B): T =
        authed(HttpMethod.Put, path) { jsonBody(body) }.body()

    private suspend fun delete(path: String) {
        authed(HttpMethod.Delete, path)
    }

    // ---------- auth ----------
    suspend fun register(email: String, password: String, displayName: String): User =
        storeAuth(send(HttpMethod.Post, "/auth/register", null) { jsonBody(RegisterRequest(email, password, displayName)) })

    suspend fun login(email: String, password: String): User =
        storeAuth(send(HttpMethod.Post, "/auth/login", null) { jsonBody(LoginRequest(email, password)) })

    private suspend fun storeAuth(res: HttpResponse): User {
        val auth = res.ensureOk().body<AuthResponse>()
        session.accessToken = auth.accessToken
        session.refreshToken = auth.refreshToken
        session.userJson = AppJson.encodeToString(User.serializer(), auth.user)
        _sessionExpired.value = false
        return auth.user
    }

    suspend fun logout() {
        val refresh = session.refreshToken
        session.clearSession()
        if (refresh != null) {
            runCatching { send(HttpMethod.Post, "/auth/logout", null) { jsonBody(RefreshRequest(refresh)) } }
        }
    }

    // ---------- groups & members ----------
    suspend fun groups(): List<GroupSummary> = get("/groups")
    suspend fun createGroup(name: String): GroupDetail = post("/groups", NameBody(name))
    suspend fun group(id: String): GroupDetail = get("/groups/$id")
    suspend fun renameGroup(id: String, name: String): GroupDetail = patch("/groups/$id", NameBody(name))
    suspend fun deleteGroup(id: String) = delete("/groups/$id")
    suspend fun leaveGroup(id: String) { authed(HttpMethod.Post, "/groups/$id/leave") }
    suspend fun transferOwnership(groupId: String, userId: String): GroupDetail =
        post("/groups/$groupId/transfer-ownership", TransferBody(userId))
    suspend fun setRole(groupId: String, userId: String, role: Role): List<Member> =
        patch("/groups/$groupId/members/$userId", RoleBody(role.name.lowercase()))
    suspend fun removeMember(groupId: String, userId: String) = delete("/groups/$groupId/members/$userId")

    // ---------- invites ----------
    suspend fun createInvite(groupId: String, maxUses: Int? = null): Invite =
        post("/groups/$groupId/invites", InviteCreate(maxUses = maxUses))
    suspend fun invites(groupId: String): List<Invite> = get("/groups/$groupId/invites")
    suspend fun revokeInvite(inviteId: String) = delete("/invites/$inviteId")
    suspend fun previewInvite(code: String): InvitePreview = get("/invites/${code.trim()}")
    suspend fun acceptInvite(code: String): GroupDetail = post("/invites/${code.trim()}/accept")

    // ---------- lists & items ----------
    suspend fun createList(groupId: String, name: String): ShoppingList = post("/groups/$groupId/lists", NameBody(name))
    suspend fun list(id: String): ListDetail = get("/lists/$id")
    suspend fun renameList(id: String, name: String): ShoppingList = patch("/lists/$id", NameBody(name))
    suspend fun deleteList(id: String) = delete("/lists/$id")
    suspend fun addItem(listId: String, item: ItemCreate): Item = post("/lists/$listId/items", item)
    suspend fun updateItem(itemId: String, update: ItemUpdate): Item = patch("/items/$itemId", update)
    suspend fun deleteItem(itemId: String) = delete("/items/$itemId")
    suspend fun clearChecked(listId: String): ClearCheckedResult = post("/lists/$listId/clear-checked")

    // ---------- presets ----------
    suspend fun presets(): List<Preset> = get("/presets")
    suspend fun createPreset(body: PresetBody): Preset = post("/presets", body)
    suspend fun updatePreset(id: String, body: PresetBody): Preset = put("/presets/$id", body)
    suspend fun deletePreset(id: String) = delete("/presets/$id")
    suspend fun applyPreset(listId: String, presetId: String, itemIds: List<String>?): ApplyPresetResult =
        post("/lists/$listId/apply-preset", ApplyPresetRequest(presetId, itemIds))

    // ---------- realtime ----------
    fun listSocketUrl(listId: String, token: String): String {
        val base = session.serverUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        return "$base/ws/lists/$listId?token=$token"
    }

    companion object {
        /** FastAPI errors: {"detail": "text"} or {"detail": [{"msg": ...}, ...]} for validation. */
        fun parseDetail(body: String): String? = runCatching {
            when (val detail = AppJson.parseToJsonElement(body).jsonObject["detail"]) {
                is JsonPrimitive -> detail.contentOrNull
                is JsonArray -> detail.mapNotNull {
                    (it as? JsonObject)?.get("msg")?.jsonPrimitive?.contentOrNull
                }.joinToString("\n").ifEmpty { null }
                else -> null
            }
        }.getOrNull()
    }
}

/** JSON request body; the reified type lets Ktor pick the right serializer. */
inline fun <reified B : Any> HttpRequestBuilder.jsonBody(body: B) {
    contentType(ContentType.Application.Json)
    setBody(body)
}
