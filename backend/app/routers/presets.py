import uuid

from fastapi import APIRouter, HTTPException, status
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import selectinload

from app.deps import CurrentUser, SessionDep, not_found, require_list_access
from app.models import ListItem, Preset, PresetItem, User
from app.quantity import merge_notes, merge_quantities
from app.realtime import hub
from app.routers.lists import touch_list
from app.schemas import ApplyPresetRequest, ApplyPresetResult, ItemOut, PresetIn, PresetOut

router = APIRouter(tags=["presets"])

QUANTITY_MAX = 50


async def _own_preset(session: AsyncSession, preset_id: uuid.UUID, user: User) -> Preset:
    preset = await session.scalar(
        select(Preset)
        .options(selectinload(Preset.items))
        .where(Preset.id == preset_id, Preset.owner_id == user.id)
    )
    if preset is None:
        raise not_found("Preset not found")
    return preset


def _set_items(preset: Preset, body: PresetIn) -> None:
    preset.items = [
        PresetItem(name=i.name, quantity=i.quantity or None, note=i.note or None, position=pos)
        for pos, i in enumerate(body.items)
    ]


@router.get("/presets", response_model=list[PresetOut])
async def list_presets(user: CurrentUser, session: SessionDep) -> list[Preset]:
    return list(
        (
            await session.scalars(
                select(Preset)
                .options(selectinload(Preset.items))
                .where(Preset.owner_id == user.id)
                .order_by(func.lower(Preset.name))
            )
        ).all()
    )


@router.post("/presets", response_model=PresetOut, status_code=status.HTTP_201_CREATED)
async def create_preset(body: PresetIn, user: CurrentUser, session: SessionDep) -> Preset:
    preset = Preset(owner_id=user.id, name=body.name, description=body.description or None)
    _set_items(preset, body)
    session.add(preset)
    await session.commit()
    return await _own_preset(session, preset.id, user)


@router.get("/presets/{preset_id}", response_model=PresetOut)
async def get_preset(preset_id: uuid.UUID, user: CurrentUser, session: SessionDep) -> Preset:
    return await _own_preset(session, preset_id, user)


@router.put("/presets/{preset_id}", response_model=PresetOut)
async def replace_preset(
    preset_id: uuid.UUID, body: PresetIn, user: CurrentUser, session: SessionDep
) -> Preset:
    preset = await _own_preset(session, preset_id, user)
    preset.name = body.name
    preset.description = body.description or None
    _set_items(preset, body)
    preset.updated_at = func.now()
    await session.commit()
    session.expunge(preset)
    return await _own_preset(session, preset_id, user)


@router.delete("/presets/{preset_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_preset(preset_id: uuid.UUID, user: CurrentUser, session: SessionDep) -> None:
    preset = await _own_preset(session, preset_id, user)
    await session.delete(preset)
    await session.commit()


@router.post("/lists/{list_id}/apply-preset", response_model=ApplyPresetResult)
async def apply_preset(
    list_id: uuid.UUID, body: ApplyPresetRequest, user: CurrentUser, session: SessionDep
) -> ApplyPresetResult:
    await require_list_access(session, list_id, user)
    preset = await _own_preset(session, body.preset_id, user)

    chosen = preset.items
    if body.item_ids is not None:
        wanted = set(body.item_ids)
        unknown = wanted - {i.id for i in preset.items}
        if unknown:
            raise HTTPException(422, "Some items don't belong to this preset")
        chosen = [i for i in preset.items if i.id in wanted]

    # Open (not yet bought) items on the list, by case-insensitive name.
    open_items = (
        await session.scalars(
            select(ListItem)
            .where(ListItem.list_id == list_id, ListItem.is_checked.is_(False))
            .order_by(ListItem.created_at)
            .with_for_update()
        )
    ).all()
    by_name: dict[str, ListItem] = {}
    for item in open_items:
        by_name.setdefault(item.name.strip().lower(), item)

    added: list[ListItem] = []
    merged: dict[uuid.UUID, ListItem] = {}
    for p_item in chosen:
        key = p_item.name.strip().lower()
        existing = by_name.get(key)
        if existing is not None:
            quantity = merge_quantities(existing.quantity, p_item.quantity)
            existing.quantity = quantity[:QUANTITY_MAX] if quantity else None
            existing.note = merge_notes(existing.note, p_item.note)
            if existing.id is not None and existing not in added:
                merged[existing.id] = existing
        else:
            new_item = ListItem(
                list_id=list_id,
                name=p_item.name,
                quantity=p_item.quantity,
                note=p_item.note,
                created_by=user.id,
            )
            session.add(new_item)
            added.append(new_item)
            by_name[key] = new_item  # a preset listing the same thing twice merges into one

    await touch_list(session, list_id)
    await session.commit()
    for item in [*added, *merged.values()]:
        await session.refresh(item)

    result = ApplyPresetResult(
        added=[ItemOut.model_validate(i) for i in added],
        merged=[ItemOut.model_validate(i) for i in merged.values()],
    )
    for item_out in result.added:
        await hub.publish(list_id, "item.created", item_out)
    for item_out in result.merged:
        await hub.publish(list_id, "item.updated", item_out)
    return result
