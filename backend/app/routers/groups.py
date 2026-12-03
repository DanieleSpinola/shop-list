import uuid
from collections.abc import Sequence

from fastapi import APIRouter, HTTPException, status
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.deps import (
    CurrentUser,
    SessionDep,
    forbidden,
    get_membership,
    not_found,
    require_manager,
    require_member,
)
from app.models import Group, GroupMember, ListItem, Role, ShoppingList, User
from app.realtime import hub
from app.schemas import (
    GroupCreate,
    GroupDetail,
    GroupSummary,
    GroupUpdate,
    ListSummary,
    MemberOut,
    RoleUpdate,
    TransferOwnership,
)

router = APIRouter(tags=["groups"])


async def build_summaries(
    session: AsyncSession, memberships: Sequence[tuple[GroupMember, Group]]
) -> list[GroupSummary]:
    group_ids = [g.id for _, g in memberships]
    if not group_ids:
        return []

    member_counts = dict(
        (
            await session.execute(
                select(GroupMember.group_id, func.count())
                .where(GroupMember.group_id.in_(group_ids))
                .group_by(GroupMember.group_id)
            )
        ).all()
    )

    list_rows = (
        await session.execute(
            select(
                ShoppingList.id,
                ShoppingList.group_id,
                ShoppingList.name,
                ShoppingList.updated_at,
                func.count(ListItem.id),
                func.count(ListItem.id).filter(ListItem.is_checked.is_(False)),
            )
            .outerjoin(ListItem, ListItem.list_id == ShoppingList.id)
            .where(ShoppingList.group_id.in_(group_ids))
            .group_by(ShoppingList.id)
            .order_by(ShoppingList.created_at)
        )
    ).all()
    lists_by_group: dict[uuid.UUID, list[ListSummary]] = {gid: [] for gid in group_ids}
    for list_id, group_id, name, updated_at, total, open_ in list_rows:
        lists_by_group[group_id].append(
            ListSummary(
                id=list_id, name=name, updated_at=updated_at, total_items=total, open_items=open_
            )
        )

    return [
        GroupSummary(
            id=g.id,
            name=g.name,
            my_role=m.role,
            member_count=member_counts.get(g.id, 0),
            lists=lists_by_group[g.id],
        )
        for m, g in memberships
    ]


async def _members(session: AsyncSession, group_id: uuid.UUID) -> list[MemberOut]:
    rows = (
        await session.execute(
            select(GroupMember, User)
            .join(User, User.id == GroupMember.user_id)
            .where(GroupMember.group_id == group_id)
            .order_by(GroupMember.joined_at)
        )
    ).all()
    order = {Role.OWNER: 0, Role.ADMIN: 1, Role.MEMBER: 2}
    members = [
        MemberOut(
            user_id=u.id,
            display_name=u.display_name,
            email=u.email,
            role=m.role,
            joined_at=m.joined_at,
        )
        for m, u in rows
    ]
    return sorted(members, key=lambda mo: order[Role(mo.role)])


async def group_detail(session: AsyncSession, membership: GroupMember, group: Group) -> GroupDetail:
    [summary] = await build_summaries(session, [(membership, group)])
    return GroupDetail(
        **summary.model_dump(),
        created_at=group.created_at,
        members=await _members(session, group.id),
    )


async def _kick(session: AsyncSession, group_id: uuid.UUID, user_id: uuid.UUID) -> None:
    list_ids = (
        await session.scalars(select(ShoppingList.id).where(ShoppingList.group_id == group_id))
    ).all()
    await hub.kick_user(list_ids, user_id)


# ---------- groups ----------
@router.get("/groups", response_model=list[GroupSummary])
async def list_groups(user: CurrentUser, session: SessionDep) -> list[GroupSummary]:
    rows = (
        await session.execute(
            select(GroupMember, Group)
            .join(Group, Group.id == GroupMember.group_id)
            .where(GroupMember.user_id == user.id)
            .order_by(Group.created_at)
        )
    ).all()
    return await build_summaries(session, [(m, g) for m, g in rows])


@router.post("/groups", response_model=GroupDetail, status_code=status.HTTP_201_CREATED)
async def create_group(body: GroupCreate, user: CurrentUser, session: SessionDep) -> GroupDetail:
    group = Group(name=body.name, created_by=user.id)
    session.add(group)
    await session.flush()
    membership = GroupMember(group_id=group.id, user_id=user.id, role=Role.OWNER.value)
    session.add(membership)
    await session.commit()
    await session.refresh(group)
    await session.refresh(membership)
    return await group_detail(session, membership, group)


@router.get("/groups/{group_id}", response_model=GroupDetail)
async def get_group(group_id: uuid.UUID, user: CurrentUser, session: SessionDep) -> GroupDetail:
    membership = await require_member(session, group_id, user)
    group = await session.get(Group, group_id)
    assert group is not None  # noqa: S101 - FK guarantees it
    return await group_detail(session, membership, group)


@router.patch("/groups/{group_id}", response_model=GroupDetail)
async def rename_group(
    group_id: uuid.UUID, body: GroupUpdate, user: CurrentUser, session: SessionDep
) -> GroupDetail:
    membership = await require_manager(session, group_id, user)
    group = await session.get(Group, group_id)
    assert group is not None  # noqa: S101
    group.name = body.name
    await session.commit()
    return await group_detail(session, membership, group)


@router.delete("/groups/{group_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_group(group_id: uuid.UUID, user: CurrentUser, session: SessionDep) -> None:
    membership = await require_member(session, group_id, user)
    if membership.role != Role.OWNER:
        raise forbidden("Only the group owner can delete the group")
    list_ids = (
        await session.scalars(select(ShoppingList.id).where(ShoppingList.group_id == group_id))
    ).all()
    group = await session.get(Group, group_id)
    await session.delete(group)
    await session.commit()
    for list_id in list_ids:
        await hub.close_list(list_id)


@router.post("/groups/{group_id}/leave", status_code=status.HTTP_204_NO_CONTENT)
async def leave_group(group_id: uuid.UUID, user: CurrentUser, session: SessionDep) -> None:
    membership = await require_member(session, group_id, user)
    if membership.role == Role.OWNER:
        raise HTTPException(
            status.HTTP_409_CONFLICT,
            "The owner must transfer ownership or delete the group before leaving",
        )
    await session.delete(membership)
    await session.commit()
    await _kick(session, group_id, user.id)


@router.post("/groups/{group_id}/transfer-ownership", response_model=GroupDetail)
async def transfer_ownership(
    group_id: uuid.UUID, body: TransferOwnership, user: CurrentUser, session: SessionDep
) -> GroupDetail:
    membership = await require_member(session, group_id, user)
    if membership.role != Role.OWNER:
        raise forbidden("Only the group owner can transfer ownership")
    if body.user_id == user.id:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "You already own this group")
    target = await get_membership(session, group_id, body.user_id)
    if target is None:
        raise not_found("Member not found")
    # Demote first so the "one owner per group" index is never violated.
    membership.role = Role.ADMIN.value
    await session.flush()
    target.role = Role.OWNER.value
    await session.commit()
    group = await session.get(Group, group_id)
    assert group is not None  # noqa: S101
    return await group_detail(session, membership, group)


# ---------- members ----------
@router.get("/groups/{group_id}/members", response_model=list[MemberOut])
async def list_members(
    group_id: uuid.UUID, user: CurrentUser, session: SessionDep
) -> list[MemberOut]:
    await require_member(session, group_id, user)
    return await _members(session, group_id)


@router.patch("/groups/{group_id}/members/{user_id}", response_model=list[MemberOut])
async def change_role(
    group_id: uuid.UUID,
    user_id: uuid.UUID,
    body: RoleUpdate,
    user: CurrentUser,
    session: SessionDep,
) -> list[MemberOut]:
    me = await require_manager(session, group_id, user)
    target = await get_membership(session, group_id, user_id)
    if target is None:
        raise not_found("Member not found")
    if target.role == Role.OWNER:
        raise forbidden("The owner's role can only change by transferring ownership")
    if body.role == Role.MEMBER and target.role == Role.ADMIN and me.role != Role.OWNER:
        raise forbidden("Only the owner can demote an admin")
    target.role = body.role
    await session.commit()
    return await _members(session, group_id)


@router.delete("/groups/{group_id}/members/{user_id}", status_code=status.HTTP_204_NO_CONTENT)
async def remove_member(
    group_id: uuid.UUID, user_id: uuid.UUID, user: CurrentUser, session: SessionDep
) -> None:
    me = await require_manager(session, group_id, user)
    if user_id == user.id:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "Use 'leave group' to remove yourself")
    target = await get_membership(session, group_id, user_id)
    if target is None:
        raise not_found("Member not found")
    if target.role == Role.OWNER:
        raise forbidden("The owner cannot be removed")
    if target.role == Role.ADMIN and me.role != Role.OWNER:
        raise forbidden("Only the owner can remove an admin")
    await session.delete(target)
    await session.commit()
    await _kick(session, group_id, user_id)
