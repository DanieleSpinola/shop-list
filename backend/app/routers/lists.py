import uuid

from fastapi import APIRouter, status
from sqlalchemy import delete, func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.deps import (
    CurrentUser,
    SessionDep,
    require_item_access,
    require_list_access,
    require_member,
)
from app.models import Group, ListItem, ShoppingList
from app.realtime import hub
from app.schemas import (
    ClearCheckedResult,
    ItemCreate,
    ItemOut,
    ItemUpdate,
    ListCreate,
    ListDetail,
    ListOut,
    ListUpdate,
)
from app.security import now_utc

router = APIRouter(tags=["lists"])


def item_order():
    # Open items first, then bought ones; oldest first inside each block.
    return (ListItem.is_checked, ListItem.created_at, ListItem.id)


async def touch_list(session: AsyncSession, list_id: uuid.UUID) -> None:
    await session.execute(
        update(ShoppingList).where(ShoppingList.id == list_id).values(updated_at=func.now())
    )


async def _items(session: AsyncSession, list_id: uuid.UUID) -> list[ListItem]:
    return list(
        (
            await session.scalars(
                select(ListItem).where(ListItem.list_id == list_id).order_by(*item_order())
            )
        ).all()
    )


# ---------- lists ----------
@router.get("/groups/{group_id}/lists", response_model=list[ListOut])
async def list_lists(
    group_id: uuid.UUID, user: CurrentUser, session: SessionDep
) -> list[ShoppingList]:
    await require_member(session, group_id, user)
    return list(
        (
            await session.scalars(
                select(ShoppingList)
                .where(ShoppingList.group_id == group_id)
                .order_by(ShoppingList.created_at)
            )
        ).all()
    )


@router.post(
    "/groups/{group_id}/lists", response_model=ListOut, status_code=status.HTTP_201_CREATED
)
async def create_list(
    group_id: uuid.UUID, body: ListCreate, user: CurrentUser, session: SessionDep
) -> ShoppingList:
    await require_member(session, group_id, user)
    shopping_list = ShoppingList(group_id=group_id, name=body.name, created_by=user.id)
    session.add(shopping_list)
    await session.commit()
    await session.refresh(shopping_list)
    return shopping_list


@router.get("/lists/{list_id}", response_model=ListDetail)
async def get_list(list_id: uuid.UUID, user: CurrentUser, session: SessionDep) -> ListDetail:
    shopping_list = await require_list_access(session, list_id, user)
    group = await session.get(Group, shopping_list.group_id)
    assert group is not None  # noqa: S101
    return ListDetail(
        **ListOut.model_validate(shopping_list).model_dump(),
        group_name=group.name,
        items=[ItemOut.model_validate(i) for i in await _items(session, list_id)],
    )


@router.patch("/lists/{list_id}", response_model=ListOut)
async def rename_list(
    list_id: uuid.UUID, body: ListUpdate, user: CurrentUser, session: SessionDep
) -> ShoppingList:
    shopping_list = await require_list_access(session, list_id, user)
    shopping_list.name = body.name
    await session.commit()
    await session.refresh(shopping_list)
    out = ListOut.model_validate(shopping_list)
    await hub.publish(list_id, "list.updated", out)
    return shopping_list


@router.delete("/lists/{list_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_list(list_id: uuid.UUID, user: CurrentUser, session: SessionDep) -> None:
    shopping_list = await require_list_access(session, list_id, user)
    await session.delete(shopping_list)
    await session.commit()
    await hub.publish(list_id, "list.deleted", {"id": list_id})
    await hub.close_list(list_id)


# ---------- items ----------
@router.get("/lists/{list_id}/items", response_model=list[ItemOut])
async def list_items(list_id: uuid.UUID, user: CurrentUser, session: SessionDep) -> list[ListItem]:
    await require_list_access(session, list_id, user)
    return await _items(session, list_id)


@router.post("/lists/{list_id}/items", response_model=ItemOut, status_code=status.HTTP_201_CREATED)
async def add_item(
    list_id: uuid.UUID, body: ItemCreate, user: CurrentUser, session: SessionDep
) -> ListItem:
    await require_list_access(session, list_id, user)
    item = ListItem(
        list_id=list_id,
        name=body.name,
        quantity=body.quantity or None,
        note=body.note or None,
        created_by=user.id,
    )
    session.add(item)
    await touch_list(session, list_id)
    await session.commit()
    await session.refresh(item)
    await hub.publish(list_id, "item.created", ItemOut.model_validate(item))
    return item


@router.patch("/items/{item_id}", response_model=ItemOut)
async def update_item(
    item_id: uuid.UUID, body: ItemUpdate, user: CurrentUser, session: SessionDep
) -> ListItem:
    item, _ = await require_item_access(session, item_id, user)
    fields = body.model_dump(exclude_unset=True)
    if "name" in fields and fields["name"] is not None:
        item.name = fields["name"]
    if "quantity" in fields:
        item.quantity = fields["quantity"] or None
    if "note" in fields:
        item.note = fields["note"] or None
    if "is_checked" in fields and fields["is_checked"] is not None:
        if fields["is_checked"] and not item.is_checked:
            item.is_checked, item.checked_by, item.checked_at = True, user.id, now_utc()
        elif not fields["is_checked"] and item.is_checked:
            item.is_checked, item.checked_by, item.checked_at = False, None, None
    await touch_list(session, item.list_id)
    await session.commit()
    await session.refresh(item)
    await hub.publish(item.list_id, "item.updated", ItemOut.model_validate(item))
    return item


@router.delete("/items/{item_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_item(item_id: uuid.UUID, user: CurrentUser, session: SessionDep) -> None:
    item, _ = await require_item_access(session, item_id, user)
    list_id = item.list_id
    await session.delete(item)
    await touch_list(session, list_id)
    await session.commit()
    await hub.publish(list_id, "item.deleted", {"id": item_id})


@router.post("/lists/{list_id}/clear-checked", response_model=ClearCheckedResult)
async def clear_checked(
    list_id: uuid.UUID, user: CurrentUser, session: SessionDep
) -> ClearCheckedResult:
    await require_list_access(session, list_id, user)
    deleted = (
        await session.scalars(
            delete(ListItem)
            .where(ListItem.list_id == list_id, ListItem.is_checked.is_(True))
            .returning(ListItem.id)
        )
    ).all()
    await touch_list(session, list_id)
    await session.commit()
    result = ClearCheckedResult(deleted_ids=list(deleted))
    if deleted:
        await hub.publish(list_id, "items.cleared", result)
    return result
