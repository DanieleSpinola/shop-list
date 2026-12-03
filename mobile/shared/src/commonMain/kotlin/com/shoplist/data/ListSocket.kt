package com.shoplist.data

import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

private const val CLOSE_GONE: Short = 4404
private const val CLOSE_REMOVED: Short = 4403

/**
 * Live events for one list. Reconnects with back-off while collected and emits
 * [ListEvent.Connected] on every (re)connection so the screen can reload missed changes.
 * Emits [ListEvent.ListDeleted] and completes when the list is gone or access was removed.
 */
fun ApiClient.listEvents(listId: String): Flow<ListEvent> = callbackFlow {
    val producer = this
    val job = launch {
        var backoffMs = 1_000L
        while (isActive) {
            var closeCode: Short? = null
            try {
                val token = session.accessToken ?: refreshTokens()
                wsHttp.webSocket(urlString = listSocketUrl(listId, token)) {
                    val ws = this
                    producer.trySend(ListEvent.Connected)
                    backoffMs = 1_000L
                    val pinger = launch {
                        while (isActive) {
                            delay(25_000)
                            ws.outgoing.send(Frame.Text("ping"))
                        }
                    }
                    try {
                        for (frame in ws.incoming) {
                            if (frame !is Frame.Text) continue
                            val text = frame.readText()
                            if (text != "pong") parseListEvent(text)?.let { producer.trySend(it) }
                        }
                    } finally {
                        pinger.cancel()
                    }
                    closeCode = ws.closeReason.await()?.code
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionExpiredException) {
                break
            } catch (_: Throwable) {
                // Handshake refused or network error, handled below.
            }

            if (closeCode == CLOSE_GONE || closeCode == CLOSE_REMOVED) {
                producer.trySend(ListEvent.ListDeleted)
                break
            }
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
            // A refused handshake is usually an expired access token. A plain API call refreshes
            // it, and tells us if the list is gone (404) so we can stop retrying.
            try {
                list(listId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionExpiredException) {
                break
            } catch (e: ApiException) {
                if (e.status == 404) {
                    producer.trySend(ListEvent.ListDeleted)
                    break
                }
            } catch (_: Throwable) {
                // still offline
            }
        }
        producer.channel.close()
    }
    awaitClose { job.cancel() }
}

internal fun parseListEvent(text: String): ListEvent? = runCatching {
    val raw = AppJson.decodeFromString(RawListEvent.serializer(), text)
    when (raw.type) {
        "item.created", "item.updated" ->
            ListEvent.ItemUpserted(AppJson.decodeFromJsonElement(Item.serializer(), raw.data))
        "item.deleted" -> ListEvent.ItemDeleted(raw.data.getValue("id").jsonPrimitive.content)
        "items.cleared" -> ListEvent.ItemsCleared(
            (raw.data.getValue("deleted_ids") as JsonArray).map { it.jsonPrimitive.content },
        )
        "list.updated" -> raw.data["name"]?.jsonPrimitive?.contentOrNull?.let { ListEvent.Renamed(it) }
        "list.deleted" -> ListEvent.ListDeleted
        else -> null
    }
}.getOrNull()
