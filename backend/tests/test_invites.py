import asyncpg

from tests.conftest import _raw_dsn


async def test_invite_flow(client, make_user, make_group):
    alice, bob = await make_user("alice"), await make_user("bob")
    group = await make_group(alice)
    gid = group["id"]

    res = await client.post(f"/groups/{gid}/invites", json={"max_uses": 2}, headers=alice.headers)
    assert res.status_code == 201
    invite = res.json()
    assert len(invite["code"]) == 10

    preview = await client.get(f"/invites/{invite['code'].lower()}", headers=bob.headers)
    assert preview.status_code == 200
    assert preview.json()["group_name"] == "Home"
    assert preview.json()["invited_by"] == "alice"
    assert preview.json()["already_member"] is False

    res = await client.post(f"/invites/{invite['code']}/accept", headers=bob.headers)
    assert res.status_code == 200
    assert res.json()["my_role"] == "member"
    assert res.json()["member_count"] == 2

    # Accepting again is idempotent and doesn't consume another use.
    res = await client.post(f"/invites/{invite['code']}/accept", headers=bob.headers)
    assert res.status_code == 200
    invites = (await client.get(f"/groups/{gid}/invites", headers=alice.headers)).json()
    assert invites[0]["use_count"] == 1


async def test_single_use_invite_runs_out(client, make_user, make_group):
    alice, bob, carol = [await make_user(n) for n in ("alice", "bob", "carol")]
    group = await make_group(alice)
    code = (
        await client.post(
            f"/groups/{group['id']}/invites", json={"max_uses": 1}, headers=alice.headers
        )
    ).json()["code"]
    assert (await client.post(f"/invites/{code}/accept", headers=bob.headers)).status_code == 200
    assert (await client.post(f"/invites/{code}/accept", headers=carol.headers)).status_code == 404
    # Used-up invites disappear from the active list.
    assert (await client.get(f"/groups/{group['id']}/invites", headers=alice.headers)).json() == []


async def test_only_managers_handle_invites(client, make_user, make_group):
    alice, bob, mallory = [await make_user(n) for n in ("alice", "bob", "mallory")]
    group = await make_group(alice, bob)
    gid = group["id"]
    assert (
        await client.post(f"/groups/{gid}/invites", json={}, headers=bob.headers)
    ).status_code == 403
    assert (await client.get(f"/groups/{gid}/invites", headers=bob.headers)).status_code == 403

    invite = (await client.post(f"/groups/{gid}/invites", json={}, headers=alice.headers)).json()
    assert (await client.delete(f"/invites/{invite['id']}", headers=bob.headers)).status_code == 403
    assert (
        await client.delete(f"/invites/{invite['id']}", headers=mallory.headers)
    ).status_code == 404
    assert (
        await client.delete(f"/invites/{invite['id']}", headers=alice.headers)
    ).status_code == 204
    # Revoked invites can't be used.
    assert (
        await client.post(f"/invites/{invite['code']}/accept", headers=mallory.headers)
    ).status_code == 404


async def test_expired_invite(client, make_user, make_group):
    alice, bob = await make_user("alice"), await make_user("bob")
    group = await make_group(alice)
    code = (
        await client.post(
            f"/groups/{group['id']}/invites", json={"expires_in_hours": 1}, headers=alice.headers
        )
    ).json()["code"]
    conn = await asyncpg.connect(_raw_dsn())
    await conn.execute("UPDATE group_invites SET expires_at = now() - interval '1 minute'")
    await conn.close()
    assert (await client.get(f"/invites/{code}", headers=bob.headers)).status_code == 404


async def test_unknown_invite(client, make_user):
    bob = await make_user("bob")
    assert (await client.post("/invites/NOPE/accept", headers=bob.headers)).status_code == 404
