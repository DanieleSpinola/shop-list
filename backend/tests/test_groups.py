async def test_create_and_list_groups_with_lists(client, make_user, make_group, make_list):
    alice = await make_user("alice")
    group = await make_group(alice, name="Family")
    assert group["my_role"] == "owner"
    assert group["member_count"] == 1
    assert group["members"][0]["role"] == "owner"

    lst = await make_list(alice, group["id"])
    await client.post(f"/lists/{lst['id']}/items", json={"name": "Milk"}, headers=alice.headers)

    res = await client.get("/groups", headers=alice.headers)
    assert res.status_code == 200
    [g] = res.json()
    assert g["name"] == "Family"
    assert g["lists"][0]["name"] == "Groceries"
    assert g["lists"][0]["open_items"] == 1
    assert g["lists"][0]["total_items"] == 1


async def test_non_member_gets_404(client, make_user, make_group):
    alice, mallory = await make_user("alice"), await make_user("mallory")
    group = await make_group(alice)
    for method, path in [
        ("get", f"/groups/{group['id']}"),
        ("get", f"/groups/{group['id']}/members"),
        ("get", f"/groups/{group['id']}/lists"),
        ("post", f"/groups/{group['id']}/leave"),
    ]:
        res = await client.request(method, path, headers=mallory.headers)
        assert res.status_code == 404, path
    assert (await client.get("/groups", headers=mallory.headers)).json() == []


async def test_rename_requires_manager(client, make_user, make_group):
    alice, bob = await make_user("alice"), await make_user("bob")
    group = await make_group(alice, bob)
    res = await client.patch(f"/groups/{group['id']}", json={"name": "New"}, headers=bob.headers)
    assert res.status_code == 403
    res = await client.patch(f"/groups/{group['id']}", json={"name": "New"}, headers=alice.headers)
    assert res.status_code == 200
    assert res.json()["name"] == "New"


async def test_roles_and_member_removal_rules(client, make_user, make_group):
    owner, admin, m1, m2 = [await make_user(n) for n in ("owner", "admin", "m1", "m2")]
    group = await make_group(owner, admin, m1, m2)
    gid = group["id"]

    # Members can't manage.
    res = await client.patch(
        f"/groups/{gid}/members/{m2.id}", json={"role": "admin"}, headers=m1.headers
    )
    assert res.status_code == 403
    res = await client.delete(f"/groups/{gid}/members/{m2.id}", headers=m1.headers)
    assert res.status_code == 403

    # Owner promotes admin.
    res = await client.patch(
        f"/groups/{gid}/members/{admin.id}", json={"role": "admin"}, headers=owner.headers
    )
    assert res.status_code == 200
    assert {m["user_id"]: m["role"] for m in res.json()}[admin.id] == "admin"

    # Admin can promote a member, but not demote an admin.
    res = await client.patch(
        f"/groups/{gid}/members/{m1.id}", json={"role": "admin"}, headers=admin.headers
    )
    assert res.status_code == 200
    res = await client.patch(
        f"/groups/{gid}/members/{m1.id}", json={"role": "member"}, headers=admin.headers
    )
    assert res.status_code == 403
    res = await client.patch(
        f"/groups/{gid}/members/{m1.id}", json={"role": "member"}, headers=owner.headers
    )
    assert res.status_code == 200

    # Nobody can change the owner's role directly.
    res = await client.patch(
        f"/groups/{gid}/members/{owner.id}", json={"role": "member"}, headers=admin.headers
    )
    assert res.status_code == 403

    # Admin can remove a member, not the owner, not another admin.
    assert (
        await client.delete(f"/groups/{gid}/members/{m2.id}", headers=admin.headers)
    ).status_code == 204
    assert (
        await client.delete(f"/groups/{gid}/members/{owner.id}", headers=admin.headers)
    ).status_code == 403
    await client.patch(
        f"/groups/{gid}/members/{m1.id}", json={"role": "admin"}, headers=owner.headers
    )
    assert (
        await client.delete(f"/groups/{gid}/members/{m1.id}", headers=admin.headers)
    ).status_code == 403
    # Owner can remove an admin.
    assert (
        await client.delete(f"/groups/{gid}/members/{m1.id}", headers=owner.headers)
    ).status_code == 204
    # Removing yourself goes through "leave"; unknown member is 404.
    assert (
        await client.delete(f"/groups/{gid}/members/{admin.id}", headers=admin.headers)
    ).status_code == 400
    assert (
        await client.delete(f"/groups/{gid}/members/{m2.id}", headers=owner.headers)
    ).status_code == 404
    assert (
        await client.patch(
            f"/groups/{gid}/members/{m2.id}", json={"role": "admin"}, headers=owner.headers
        )
    ).status_code == 404

    members = (await client.get(f"/groups/{gid}/members", headers=owner.headers)).json()
    assert [m["role"] for m in members] == ["owner", "admin"]
    # The removed member lost access.
    assert (await client.get(f"/groups/{gid}", headers=m2.headers)).status_code == 404


async def test_leave_and_owner_cannot_leave(client, make_user, make_group):
    alice, bob = await make_user("alice"), await make_user("bob")
    group = await make_group(alice, bob)
    assert (
        await client.post(f"/groups/{group['id']}/leave", headers=alice.headers)
    ).status_code == 409
    assert (
        await client.post(f"/groups/{group['id']}/leave", headers=bob.headers)
    ).status_code == 204
    assert (await client.get("/groups", headers=bob.headers)).json() == []


async def test_transfer_ownership(client, make_user, make_group):
    alice, bob, carol = await make_user("alice"), await make_user("bob"), await make_user("carol")
    group = await make_group(alice, bob)
    gid = group["id"]

    assert (
        await client.post(
            f"/groups/{gid}/transfer-ownership", json={"user_id": alice.id}, headers=bob.headers
        )
    ).status_code == 403
    assert (
        await client.post(
            f"/groups/{gid}/transfer-ownership", json={"user_id": alice.id}, headers=alice.headers
        )
    ).status_code == 400
    assert (
        await client.post(
            f"/groups/{gid}/transfer-ownership", json={"user_id": carol.id}, headers=alice.headers
        )
    ).status_code == 404

    res = await client.post(
        f"/groups/{gid}/transfer-ownership", json={"user_id": bob.id}, headers=alice.headers
    )
    assert res.status_code == 200
    roles = {m["user_id"]: m["role"] for m in res.json()["members"]}
    assert roles == {alice.id: "admin", bob.id: "owner"}
    # Alice can leave now.
    assert (await client.post(f"/groups/{gid}/leave", headers=alice.headers)).status_code == 204


async def test_delete_group_owner_only(client, make_user, make_group, make_list):
    alice, bob = await make_user("alice"), await make_user("bob")
    group = await make_group(alice, bob)
    lst = await make_list(alice, group["id"])
    assert (await client.delete(f"/groups/{group['id']}", headers=bob.headers)).status_code == 403
    assert (await client.delete(f"/groups/{group['id']}", headers=alice.headers)).status_code == 204
    assert (await client.get(f"/lists/{lst['id']}", headers=alice.headers)).status_code == 404


async def test_health(client):
    res = await client.get("/health")
    assert res.json() == {"status": "ok"}
