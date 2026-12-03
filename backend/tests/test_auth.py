from datetime import timedelta

import jwt

from app.security import create_access_token, decode_access_token, verify_password


async def test_register_login_me(client, make_user):
    alice = await make_user("alice")
    assert alice.data["user"]["email"] == "alice@example.com"

    res = await client.get("/me", headers=alice.headers)
    assert res.status_code == 200
    assert res.json()["display_name"] == "alice"

    res = await client.post(
        "/auth/login", json={"email": "ALICE@example.com", "password": "password123"}
    )
    assert res.status_code == 200
    assert res.json()["user"]["id"] == alice.id


async def test_register_duplicate_email_case_insensitive(client, make_user):
    await make_user("bob")
    res = await client.post(
        "/auth/register",
        json={"email": "Bob@Example.com", "password": "password123", "display_name": "B"},
    )
    assert res.status_code == 409


async def test_register_validation(client):
    res = await client.post(
        "/auth/register", json={"email": "not-an-email", "password": "x", "display_name": ""}
    )
    assert res.status_code == 422


async def test_login_wrong_password_and_unknown_user(client, make_user):
    await make_user("carol")
    res = await client.post(
        "/auth/login", json={"email": "carol@example.com", "password": "wrong-pass"}
    )
    assert res.status_code == 401
    res = await client.post(
        "/auth/login", json={"email": "nobody@example.com", "password": "password123"}
    )
    assert res.status_code == 401


async def test_protected_requires_valid_token(client):
    assert (await client.get("/me")).status_code == 401
    res = await client.get("/me", headers={"Authorization": "Bearer garbage"})
    assert res.status_code == 401


async def test_refresh_rotation_and_reuse_detection(client, make_user):
    dave = await make_user("dave")
    res = await client.post("/auth/refresh", json={"refresh_token": dave.refresh})
    assert res.status_code == 200
    second = res.json()["refresh_token"]
    assert second != dave.refresh

    # Reusing the rotated token is rejected and revokes every session of the user.
    res = await client.post("/auth/refresh", json={"refresh_token": dave.refresh})
    assert res.status_code == 401
    res = await client.post("/auth/refresh", json={"refresh_token": second})
    assert res.status_code == 401


async def test_refresh_unknown_token(client):
    res = await client.post("/auth/refresh", json={"refresh_token": "nope"})
    assert res.status_code == 401


async def test_logout_revokes_refresh_token(client, make_user):
    erin = await make_user("erin")
    res = await client.post("/auth/logout", json={"refresh_token": erin.refresh})
    assert res.status_code == 204
    res = await client.post("/auth/refresh", json={"refresh_token": erin.refresh})
    assert res.status_code == 401


async def test_expired_refresh_token(client, make_user):
    import asyncpg

    from tests.conftest import _raw_dsn

    frank = await make_user("frank")
    conn = await asyncpg.connect(_raw_dsn())
    await conn.execute("UPDATE refresh_tokens SET expires_at = now() - interval '1 day'")
    await conn.close()
    res = await client.post("/auth/refresh", json={"refresh_token": frank.refresh})
    assert res.status_code == 401


async def test_update_display_name(client, make_user):
    gina = await make_user("gina")
    res = await client.patch("/me", json={"display_name": "Gina R."}, headers=gina.headers)
    assert res.status_code == 200
    assert res.json()["display_name"] == "Gina R."


def test_token_helpers():
    import uuid

    from app.config import get_settings

    uid = uuid.uuid4()
    token, expires_in = create_access_token(uid)
    assert decode_access_token(token) == uid
    assert expires_in == 15 * 60

    s = get_settings()
    refresh_like = jwt.encode({"sub": str(uid), "type": "refresh"}, s.jwt_secret, "HS256")
    assert decode_access_token(refresh_like) is None
    expired = jwt.encode({"sub": str(uid), "type": "access", "exp": 1}, s.jwt_secret, "HS256")
    assert decode_access_token(expired) is None
    assert timedelta(seconds=expires_in)
    assert verify_password("x", None) is False
    assert verify_password("x", "not-a-hash") is False
