import uuid

from fastapi import APIRouter, WebSocket, WebSocketDisconnect, status

from app.db import get_sessionmaker
from app.deps import get_membership
from app.models import ShoppingList
from app.realtime import hub
from app.security import decode_access_token

router = APIRouter(tags=["realtime"])


@router.websocket("/ws/lists/{list_id}")
async def list_updates(websocket: WebSocket, list_id: uuid.UUID) -> None:
    """Push channel for one list.

    Authenticate with `?token=<access token>` (browsers and most mobile WebSocket clients can't
    set headers reliably). Messages are JSON: ``{"type": "item.created", "list_id": ..., "data":
    {...}}`` with types item.created, item.updated, item.deleted, items.cleared, list.updated,
    list.deleted. Clients may send ``"ping"`` and receive ``"pong"``.
    """
    token = websocket.query_params.get("token", "")
    user_id = decode_access_token(token)
    if user_id is None:
        await websocket.close(code=status.WS_1008_POLICY_VIOLATION)
        return

    async with get_sessionmaker()() as session:
        shopping_list = await session.get(ShoppingList, list_id)
        allowed = shopping_list is not None and (
            await get_membership(session, shopping_list.group_id, user_id) is not None
        )
    if not allowed:
        await websocket.close(code=status.WS_1008_POLICY_VIOLATION)
        return

    await websocket.accept()
    await hub.connect(list_id, user_id, websocket)
    try:
        while True:
            message = await websocket.receive_text()
            if message == "ping":
                await websocket.send_text("pong")
    except WebSocketDisconnect:
        pass
    finally:
        await hub.disconnect(list_id, websocket)
