"""In-process WebSocket fan-out, keyed by shopping list.

This works with a single API process (the default Docker setup runs one uvicorn worker).
To scale to several workers, replace `ListHub.publish` with Postgres LISTEN/NOTIFY or Redis
pub/sub; the event format stays the same.
"""

import asyncio
import uuid
from collections import defaultdict
from collections.abc import Iterable
from typing import Any

from fastapi import WebSocket
from fastapi.encoders import jsonable_encoder

CLOSE_GONE = 4404  # list deleted
CLOSE_REMOVED = 4403  # user no longer a member of the group


class ListHub:
    def __init__(self) -> None:
        # list_id -> {socket: user_id}
        self._connections: dict[uuid.UUID, dict[WebSocket, uuid.UUID]] = defaultdict(dict)
        self._lock = asyncio.Lock()

    async def connect(self, list_id: uuid.UUID, user_id: uuid.UUID, ws: WebSocket) -> None:
        async with self._lock:
            self._connections[list_id][ws] = user_id

    async def disconnect(self, list_id: uuid.UUID, ws: WebSocket) -> None:
        async with self._lock:
            conns = self._connections.get(list_id)
            if conns is not None:
                conns.pop(ws, None)
                if not conns:
                    del self._connections[list_id]

    @staticmethod
    async def _close(sockets: Iterable[WebSocket], code: int) -> None:
        for ws in sockets:
            try:
                await ws.close(code=code)
            except Exception:  # noqa: BLE001,S110 - socket already gone
                pass

    async def close_list(self, list_id: uuid.UUID) -> None:
        """Close every socket of a list (the list or its group was deleted)."""
        async with self._lock:
            conns = self._connections.pop(list_id, {})
        await self._close(conns.keys(), CLOSE_GONE)

    async def kick_user(self, list_ids: Iterable[uuid.UUID], user_id: uuid.UUID) -> None:
        """Close a user's sockets on the given lists (they left or were removed)."""
        to_close: list[WebSocket] = []
        async with self._lock:
            for list_id in list_ids:
                conns = self._connections.get(list_id, {})
                for ws, uid in list(conns.items()):
                    if uid == user_id:
                        to_close.append(ws)
                        del conns[ws]
        await self._close(to_close, CLOSE_REMOVED)

    async def publish(self, list_id: uuid.UUID, event: str, data: Any) -> None:
        message = jsonable_encoder({"type": event, "list_id": list_id, "data": data})
        async with self._lock:
            targets = list(self._connections.get(list_id, {}).keys())
        dead: list[WebSocket] = []
        for ws in targets:
            try:
                await ws.send_json(message)
            except Exception:  # noqa: BLE001 - drop broken connections
                dead.append(ws)
        for ws in dead:
            await self.disconnect(list_id, ws)

    def connection_count(self, list_id: uuid.UUID) -> int:
        return len(self._connections.get(list_id, {}))


hub = ListHub()
