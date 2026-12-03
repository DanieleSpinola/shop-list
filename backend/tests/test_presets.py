import pytest

from app.quantity import merge_notes, merge_quantities

CAKE = {
    "name": "Cake",
    "description": "Sponge cake",
    "items": [
        {"name": "Flour", "quantity": "500 g"},
        {"name": "Eggs", "quantity": "4"},
        {"name": "Sugar", "quantity": "200 g", "note": "caster"},
        {"name": "Butter", "quantity": "1 pack"},
    ],
}


@pytest.mark.parametrize(
    ("existing", "added", "expected"),
    [
        ("2", "3", "5"),
        ("200 g", "100 g", "300 g"),
        ("1,5 kg", "0.5 kg", "2 kg"),
        ("1.5", "1.25", "2.75"),
        ("2 L", "1 l", "3 L"),
        ("2", "1 kg", "2 + 1 kg"),
        ("a few", "2", "a few + 2"),
        (None, "3", "3"),
        ("3", None, "3"),
        ("", "", None),
        ("2pcs", "3 pcs", "5 pcs"),
    ],
)
def test_merge_quantities(existing, added, expected):
    assert merge_quantities(existing, added) == expected


def test_merge_notes():
    assert merge_notes(None, "caster") == "caster"
    assert merge_notes("organic", None) == "organic"
    assert merge_notes("organic", "Organic") == "organic"
    assert merge_notes("organic", "caster") == "organic; caster"
    assert merge_notes(None, None) is None


async def test_preset_crud_and_privacy(client, make_user):
    alice, bob = await make_user("alice"), await make_user("bob")
    res = await client.post("/presets", json=CAKE, headers=alice.headers)
    assert res.status_code == 201
    preset = res.json()
    assert [i["name"] for i in preset["items"]] == ["Flour", "Eggs", "Sugar", "Butter"]
    assert [i["position"] for i in preset["items"]] == [0, 1, 2, 3]

    await client.post("/presets", json={"name": "apple pie", "items": []}, headers=alice.headers)
    names = [p["name"] for p in (await client.get("/presets", headers=alice.headers)).json()]
    assert names == ["apple pie", "Cake"]

    # Bob can't see or touch Alice's presets.
    assert (await client.get("/presets", headers=bob.headers)).json() == []
    assert (await client.get(f"/presets/{preset['id']}", headers=bob.headers)).status_code == 404
    assert (
        await client.put(f"/presets/{preset['id']}", json=CAKE, headers=bob.headers)
    ).status_code == 404
    assert (await client.delete(f"/presets/{preset['id']}", headers=bob.headers)).status_code == 404

    updated = {**CAKE, "name": "Chocolate cake", "items": [{"name": "Cocoa", "quantity": "50 g"}]}
    res = await client.put(f"/presets/{preset['id']}", json=updated, headers=alice.headers)
    assert res.status_code == 200
    assert res.json()["name"] == "Chocolate cake"
    assert [i["name"] for i in res.json()["items"]] == ["Cocoa"]

    got = (await client.get(f"/presets/{preset['id']}", headers=alice.headers)).json()
    assert got["items"][0]["quantity"] == "50 g"

    assert (
        await client.delete(f"/presets/{preset['id']}", headers=alice.headers)
    ).status_code == 204
    assert (await client.get(f"/presets/{preset['id']}", headers=alice.headers)).status_code == 404


async def test_apply_preset_merges_open_items(client, make_user, make_group, make_list):
    alice, bob = await make_user("alice"), await make_user("bob")
    group = await make_group(alice, bob)
    lid = (await make_list(alice, group["id"]))["id"]

    # Already on the list: eggs (open) and flour (already bought).
    eggs = (
        await client.post(
            f"/lists/{lid}/items", json={"name": "eggs", "quantity": "2"}, headers=bob.headers
        )
    ).json()
    flour = (
        await client.post(
            f"/lists/{lid}/items", json={"name": "Flour", "quantity": "1 kg"}, headers=bob.headers
        )
    ).json()
    await client.patch(f"/items/{flour['id']}", json={"is_checked": True}, headers=bob.headers)

    preset = (await client.post("/presets", json=CAKE, headers=alice.headers)).json()
    by_name = {i["name"]: i["id"] for i in preset["items"]}

    # Pick everything except butter.
    res = await client.post(
        f"/lists/{lid}/apply-preset",
        json={
            "preset_id": preset["id"],
            "item_ids": [by_name["Flour"], by_name["Eggs"], by_name["Sugar"]],
        },
        headers=alice.headers,
    )
    assert res.status_code == 200
    body = res.json()
    # Bought flour doesn't count, so a fresh "Flour" row is added; eggs are merged 2 + 4.
    assert sorted(i["name"] for i in body["added"]) == ["Flour", "Sugar"]
    assert [(i["id"], i["quantity"]) for i in body["merged"]] == [(eggs["id"], "6")]

    items = (await client.get(f"/lists/{lid}/items", headers=alice.headers)).json()
    open_names = sorted(i["name"] for i in items if not i["is_checked"])
    assert open_names == ["Flour", "Sugar", "eggs"]
    sugar = next(i for i in items if i["name"] == "Sugar")
    assert sugar["note"] == "caster" and sugar["created_by"] == alice.id

    # Applying all of it again merges everything that is still open.
    res = await client.post(
        f"/lists/{lid}/apply-preset", json={"preset_id": preset["id"]}, headers=alice.headers
    )
    body = res.json()
    assert [i["name"] for i in body["added"]] == ["Butter"]
    merged = {i["name"]: i["quantity"] for i in body["merged"]}
    assert merged == {"Flour": "1000 g", "eggs": "10", "Sugar": "400 g"}


async def test_apply_preset_rules(client, make_user, make_group, make_list):
    alice, bob = await make_user("alice"), await make_user("bob")
    group = await make_group(alice, bob)
    lid = (await make_list(alice, group["id"]))["id"]
    alice_preset = (await client.post("/presets", json=CAKE, headers=alice.headers)).json()
    other = (
        await client.post(
            "/presets", json={"name": "Other", "items": [{"name": "X"}]}, headers=alice.headers
        )
    ).json()

    # Can't apply someone else's preset.
    res = await client.post(
        f"/lists/{lid}/apply-preset", json={"preset_id": alice_preset["id"]}, headers=bob.headers
    )
    assert res.status_code == 404
    # Item ids must belong to the preset.
    res = await client.post(
        f"/lists/{lid}/apply-preset",
        json={"preset_id": alice_preset["id"], "item_ids": [other["items"][0]["id"]]},
        headers=alice.headers,
    )
    assert res.status_code == 422
    # Empty selection adds nothing.
    res = await client.post(
        f"/lists/{lid}/apply-preset",
        json={"preset_id": alice_preset["id"], "item_ids": []},
        headers=alice.headers,
    )
    assert res.json() == {"added": [], "merged": []}


async def test_preset_with_duplicate_names_adds_one_row(client, make_user, make_group, make_list):
    alice = await make_user("alice")
    group = await make_group(alice)
    lid = (await make_list(alice, group["id"]))["id"]
    preset = (
        await client.post(
            "/presets",
            json={"name": "Dup", "items": [{"name": "Milk", "quantity": "1 l"}, {"name": "milk"}]},
            headers=alice.headers,
        )
    ).json()
    res = await client.post(
        f"/lists/{lid}/apply-preset", json={"preset_id": preset["id"]}, headers=alice.headers
    )
    body = res.json()
    assert len(body["added"]) == 1 and body["merged"] == []
    assert body["added"][0]["quantity"] == "1 l"
