"""WebSocket tests use Starlette's synchronous TestClient (it runs the app in its own thread)."""

import pytest
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

from app.main import app
from app.realtime import CLOSE_GONE, CLOSE_REMOVED


def _register(c: TestClient, name: str) -> dict:
    res = c.post(
        "/auth/register",
        json={"email": f"{name}@example.com", "password": "password123", "display_name": name},
    )
    assert res.status_code == 201
    data = res.json()
    data["headers"] = {"Authorization": f"Bearer {data['access_token']}"}
    return data


@pytest.fixture
def setup():
    with TestClient(app) as c:
        alice, bob, mallory = (_register(c, n) for n in ("alice", "bob", "mallory"))
        group = c.post("/groups", json={"name": "Home"}, headers=alice["headers"]).json()
        code = c.post(f"/groups/{group['id']}/invites", json={}, headers=alice["headers"]).json()[
            "code"
        ]
        c.post(f"/invites/{code}/accept", headers=bob["headers"])
        lst = c.post(
            f"/groups/{group['id']}/lists", json={"name": "Groceries"}, headers=alice["headers"]
        ).json()
        yield c, alice, bob, mallory, group, lst


def test_events_are_pushed_to_members(setup):
    c, alice, bob, _, _, lst = setup
    with c.websocket_connect(f"/ws/lists/{lst['id']}?token={bob['access_token']}") as ws:
        ws.send_text("ping")
        assert ws.receive_text() == "pong"

        item = c.post(
            f"/lists/{lst['id']}/items", json={"name": "Milk"}, headers=alice["headers"]
        ).json()
        msg = ws.receive_json()
        assert msg["type"] == "item.created"
        assert msg["data"]["id"] == item["id"]

        c.patch(f"/items/{item['id']}", json={"is_checked": True}, headers=alice["headers"])
        msg = ws.receive_json()
        assert msg["type"] == "item.updated" and msg["data"]["is_checked"] is True

        c.post(f"/lists/{lst['id']}/clear-checked", headers=alice["headers"])
        msg = ws.receive_json()
        assert msg["type"] == "items.cleared" and msg["data"]["deleted_ids"] == [item["id"]]

        other = c.post(
            f"/lists/{lst['id']}/items", json={"name": "Bread"}, headers=alice["headers"]
        ).json()
        ws.receive_json()
        c.delete(f"/items/{other['id']}", headers=alice["headers"])
        assert ws.receive_json() == {
            "type": "item.deleted",
            "list_id": lst["id"],
            "data": {"id": other["id"]},
        }

        c.patch(f"/lists/{lst['id']}", json={"name": "Food"}, headers=alice["headers"])
        msg = ws.receive_json()
        assert msg["type"] == "list.updated" and msg["data"]["name"] == "Food"

        preset = c.post(
            "/presets",
            json={"name": "P", "items": [{"name": "Jam"}]},
            headers=alice["headers"],
        ).json()
        c.post(
            f"/lists/{lst['id']}/apply-preset",
            json={"preset_id": preset["id"]},
            headers=alice["headers"],
        )
        assert ws.receive_json()["data"]["name"] == "Jam"

        c.delete(f"/lists/{lst['id']}", headers=alice["headers"])
        assert ws.receive_json()["type"] == "list.deleted"
        with pytest.raises(WebSocketDisconnect) as exc:
            ws.receive_text()
        assert exc.value.code == CLOSE_GONE


def test_rejects_bad_token_and_non_members(setup):
    c, _, _, mallory, _, lst = setup
    for url in (
        f"/ws/lists/{lst['id']}?token=garbage",
        f"/ws/lists/{lst['id']}",
        f"/ws/lists/{lst['id']}?token={mallory['access_token']}",
    ):
        with pytest.raises(WebSocketDisconnect) as exc:
            with c.websocket_connect(url) as ws:
                ws.receive_text()
        assert exc.value.code == 1008


def test_removed_member_is_disconnected(setup):
    c, alice, bob, _, group, lst = setup
    with c.websocket_connect(f"/ws/lists/{lst['id']}?token={bob['access_token']}") as ws:
        ws.send_text("ping")
        assert ws.receive_text() == "pong"
        res = c.delete(
            f"/groups/{group['id']}/members/{bob['user']['id']}", headers=alice["headers"]
        )
        assert res.status_code == 204
        with pytest.raises(WebSocketDisconnect) as exc:
            ws.receive_text()
        assert exc.value.code == CLOSE_REMOVED
