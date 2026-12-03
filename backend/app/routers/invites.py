import uuid
from datetime import timedelta

from fastapi import APIRouter, HTTPException, status
from sqlalchemy import func, or_, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import get_settings
from app.deps import CurrentUser, SessionDep, get_membership, not_found, require_manager
from app.models import Group, GroupInvite, GroupMember, Role, User
from app.routers.groups import group_detail
from app.schemas import GroupDetail, InviteCreate, InviteOut, InvitePreview
from app.security import new_invite_code, now_utc

router = APIRouter(tags=["invites"])


def _is_usable(invite: GroupInvite) -> bool:
    return (
        invite.revoked_at is None
        and invite.expires_at > now_utc()
        and (invite.max_uses is None or invite.use_count < invite.max_uses)
    )


async def _invite_by_code(session: AsyncSession, code: str) -> GroupInvite:
    invite = await session.scalar(
        select(GroupInvite).where(GroupInvite.code == code.strip().upper())
    )
    if invite is None or not _is_usable(invite):
        raise not_found("Invite not found or expired")
    return invite


@router.post(
    "/groups/{group_id}/invites", response_model=InviteOut, status_code=status.HTTP_201_CREATED
)
async def create_invite(
    group_id: uuid.UUID, body: InviteCreate, user: CurrentUser, session: SessionDep
) -> GroupInvite:
    await require_manager(session, group_id, user)
    hours = body.expires_in_hours or get_settings().invite_default_hours
    invite = GroupInvite(
        group_id=group_id,
        code=new_invite_code(),
        created_by=user.id,
        expires_at=now_utc() + timedelta(hours=hours),
        max_uses=body.max_uses,
    )
    session.add(invite)
    await session.commit()
    await session.refresh(invite)
    return invite


@router.get("/groups/{group_id}/invites", response_model=list[InviteOut])
async def list_invites(
    group_id: uuid.UUID, user: CurrentUser, session: SessionDep
) -> list[GroupInvite]:
    await require_manager(session, group_id, user)
    invites = (
        await session.scalars(
            select(GroupInvite)
            .where(
                GroupInvite.group_id == group_id,
                GroupInvite.revoked_at.is_(None),
                GroupInvite.expires_at > now_utc(),
                or_(
                    GroupInvite.max_uses.is_(None),
                    GroupInvite.use_count < GroupInvite.max_uses,
                ),
            )
            .order_by(GroupInvite.created_at.desc())
        )
    ).all()
    return list(invites)


@router.delete("/invites/{invite_id}", status_code=status.HTTP_204_NO_CONTENT)
async def revoke_invite(invite_id: uuid.UUID, user: CurrentUser, session: SessionDep) -> None:
    invite = await session.get(GroupInvite, invite_id)
    if invite is None or await get_membership(session, invite.group_id, user.id) is None:
        raise not_found("Invite not found")
    await require_manager(session, invite.group_id, user)
    invite.revoked_at = now_utc()
    await session.commit()


@router.get("/invites/{code}", response_model=InvitePreview)
async def preview_invite(code: str, user: CurrentUser, session: SessionDep) -> InvitePreview:
    invite = await _invite_by_code(session, code)
    group = await session.get(Group, invite.group_id)
    assert group is not None  # noqa: S101
    inviter = await session.get(User, invite.created_by) if invite.created_by else None
    member_count = await session.scalar(
        select(func.count()).where(GroupMember.group_id == group.id)
    )
    return InvitePreview(
        code=invite.code,
        group_id=group.id,
        group_name=group.name,
        invited_by=inviter.display_name if inviter else None,
        member_count=member_count or 0,
        already_member=await get_membership(session, group.id, user.id) is not None,
    )


@router.post("/invites/{code}/accept", response_model=GroupDetail)
async def accept_invite(code: str, user: CurrentUser, session: SessionDep) -> GroupDetail:
    invite = await _invite_by_code(session, code)
    group = await session.get(Group, invite.group_id)
    assert group is not None  # noqa: S101
    membership = await get_membership(session, group.id, user.id)
    if membership is None:
        # Atomic increment that also re-checks the limit, so two people can't both take
        # the last use of a single-use invite.
        result = await session.execute(
            update(GroupInvite)
            .where(
                GroupInvite.id == invite.id,
                or_(
                    GroupInvite.max_uses.is_(None),
                    GroupInvite.use_count < GroupInvite.max_uses,
                ),
            )
            .values(use_count=GroupInvite.use_count + 1)
        )
        if result.rowcount == 0:  # pragma: no cover - race condition
            await session.rollback()
            raise HTTPException(status.HTTP_410_GONE, "This invite has been used up")
        membership = GroupMember(group_id=group.id, user_id=user.id, role=Role.MEMBER.value)
        session.add(membership)
        await session.commit()
        await session.refresh(membership)
    return await group_detail(session, membership, group)
