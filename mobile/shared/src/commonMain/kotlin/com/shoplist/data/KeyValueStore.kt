package com.shoplist.data

/** Tiny persistent key/value storage, implemented per platform. */
interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

/** In-memory store, used in tests and previews. */
class MemoryKeyValueStore : KeyValueStore {
    private val map = mutableMapOf<String, String>()
    override fun get(key: String): String? = map[key]
    override fun put(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
}

/** Session data persisted between app launches. */
class SessionStore(private val store: KeyValueStore) {
    var serverUrl: String
        get() = store.get(KEY_SERVER) ?: DEFAULT_SERVER_URL
        set(value) = store.put(KEY_SERVER, normalizeServerUrl(value))

    var accessToken: String?
        get() = store.get(KEY_ACCESS)
        set(value) = store.put(KEY_ACCESS, value)

    var refreshToken: String?
        get() = store.get(KEY_REFRESH)
        set(value) = store.put(KEY_REFRESH, value)

    var userJson: String?
        get() = store.get(KEY_USER)
        set(value) = store.put(KEY_USER, value)

    fun clearSession() {
        accessToken = null
        refreshToken = null
        userJson = null
    }

    companion object {
        /** 10.0.2.2 is the host machine as seen from the Android emulator. */
        const val DEFAULT_SERVER_URL = "http://10.0.2.2:8000"
        private const val KEY_SERVER = "server_url"
        private const val KEY_ACCESS = "access_token"
        private const val KEY_REFRESH = "refresh_token"
        private const val KEY_USER = "user"

        fun normalizeServerUrl(raw: String): String {
            var url = raw.trim().trimEnd('/')
            if (url.isNotEmpty() && !url.startsWith("http://") && !url.startsWith("https://")) {
                url = "http://$url"
            }
            return url
        }
    }
}
