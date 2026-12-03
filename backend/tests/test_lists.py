async def test_list_crud(client, make_user, make_group, make_list):
    alice, bob = await make_user("alice"), await make_user("bob")
    group = await make_group(alice, bob)
    lst = await make_list(bob, group["id"], "Hardware")

    lists = (await client.get(f"/groups/{group['id']}/lists", headers=alice.headers)).json()
    assert [x["name"] for x in lists] == ["Hardware"]

    res = await client.patch(f"/lists/{lst['id']}", json={"name": "DIY"}, headers=alice.headers)
    assert res.status_code == 200 and res.json()["name"] == "DIY"

    detail = (await client.get(f"/lists/{lst['id']}", headers=bob.headers)).json()
    assert detail["group_name"] == "Home"
    assert detail["items"] == []

    assert (await client.delete(f"/lists/{lst['id']}", headers=bob.headers)).status_code == 204
    assert (await client.get(f"/lists/{lst['id']}", headers=bob.headers)).status_code == 404


async def test_items_add_check_edit_delete(client, make_user, make_group, make_list):
    alice, bob = await make_user("alice"), await make_user("bob")
    group = await make_group(alice, bob)
    lst = await make_list(alice, group["id"])
    lid = lst["id"]

    res = await client.post(
        f"/lists/{lid}/items",
        json={"name": " Eggs ", "quantity": "6", "note": "free range"},
        headers=alice.headers,
    )
    assert res.status_code == 201
    eggs = res.json()
    assert eggs["name"] == "Eggs"
    assert eggs["is_checked"] is False

    milk = (
        await client.post(f"/lists/{lid}/items", json={"name": "Milk"}, headers=bob.headers)
    ).json()

    # Bob checks the eggs off.
    res = await client.patch(f"/items/{eggs['id']}", json={"is_checked": True}, headers=bob.headers)
    body = res.json()
    assert body["is_checked"] is True
    assert body["checked_by"] == bob.id
    assert body["checked_at"] is not None

    # Open items come first.
    items = (await client.get(f"/lists/{lid}/items", headers=alice.headers)).json()
    assert [i["name"] for i in items] == ["Milk", "Eggs"]

    # Edit fields, clear note, uncheck.
    res = await client.patch(
        f"/items/{eggs['id']}",
        json={"name": "Eggs (large)", "quantity": "12", "note": "", "is_checked": False},
        headers=alice.headers,
    )
    body = res.json()
    assert body["name"] == "Eggs (large)"
    assert body["quantity"] == "12"
    assert body["note"] is None
    assert body["is_checked"] is False and body["checked_by"] is None

    assert (await client.delete(f"/items/{milk['id']}", headers=alice.headers)).status_code == 204
    assert (await client.delete(f"/items/{milk['id']}", headers=alice.headers)).status_code == 404


async def test_clear_checked(client, make_user, make_group, make_list):
    alice = await make_user("alice")
    group = await make_group(alice)
    lid = (await make_list(alice, group["id"]))["id"]
    ids = []
    for name in ("A", "B", "C"):
        ids.append(
            (
                await client.post(f"/lists/{lid}/items", json={"name": name}, headers=alice.headers)
            ).json()["id"]
        )
    for item_id in ids[:2]:
        await client.patch(f"/items/{item_id}", json={"is_checked": True}, headers=alice.headers)

    res = await client.post(f"/lists/{lid}/clear-checked", headers=alice.headers)
    assert sorted(res.json()["deleted_ids"]) == sorted(ids[:2])
    items = (await client.get(f"/lists/{lid}/items", headers=alice.headers)).json()
    assert [i["name"] for i in items] == ["C"]
    # Nothing to clear the second time.
    res = await client.post(f"/lists/{lid}/clear-checked", headers=alice.headers)
    assert res.json()["deleted_ids"] == []


async def test_outsiders_cannot_touch_lists_or_items(client, make_user, make_group, make_list):
    alice, mallory = await make_user("alice"), await make_user("mallory")
    group = await make_group(alice)
    lid = (await make_list(alice, group["id"]))["id"]
    item = (
        await client.post(f"/lists/{lid}/items", json={"name": "Bread"}, headers=alice.headers)
    ).json()
    h = mallory.headers
    assert (
        await client.post(f"/groups/{group['id']}/lists", json={"name": "x"}, headers=h)
    ).status_code == 404
    assert (await client.get(f"/lists/{lid}", headers=h)).status_code == 404
    assert (await client.get(f"/lists/{lid}/items", headers=h)).status_code == 404
    assert (
        await client.post(f"/lists/{lid}/items", json={"name": "x"}, headers=h)
    ).status_code == 404
    assert (
        await client.patch(f"/items/{item['id']}", json={"is_checked": True}, headers=h)
    ).status_code == 404
    assert (await client.delete(f"/items/{item['id']}", headers=h)).status_code == 404
    assert (await client.post(f"/lists/{lid}/clear-checked", headers=h)).status_code == 404


async def test_item_validation(client, make_user, make_group, make_list):
    alice = await make_user("alice")
    group = await make_group(alice)
    lid = (await make_list(alice, group["id"]))["id"]
    res = await client.post(f"/lists/{lid}/items", json={"name": "   "}, headers=alice.headers)
    assert res.status_code == 422
    res = await client.post(
        f"/lists/{lid}/items", json={"name": "x", "quantity": "9" * 51}, headers=alice.headers
    )
    assert res.status_code == 422
