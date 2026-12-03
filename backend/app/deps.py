import uuid
from typing import Annotated

from fastapi import Depends, HTTPException, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.db import get_session
from app.models import GroupMember, ListItem, Role, ShoppingList, User
from app.security import decode_access_token

_bearer = HTTPBearer(auto_error=False)

SessionDep = Annotated[AsyncSession, Depends(get_session)]


async def get_current_user(
    session: SessionDep,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
) -> User:
    unauthorized = HTTPException(
        status_code=status.HTTP_401_UNAUTHORIZED,
        detail="Not authenticated",
        headers={"WWW-Authenticate": "Bearer"},
    )
    if credentials is None:
        raise unauthorized
    user_id = decode_access_token(credentials.credentials)
    if user_id is None:
        raise unauthorized
    user = await session.get(User, user_id)
    if user is None:
        raise unauthorized
    return user


CurrentUser = Annotated[User, Depends(get_current_user)]


def not_found(what: str = "Not found") -> HTTPException:
    return HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=what)


def forbidden(detail: str) -> HTTPException:
    return HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=detail)


async def get_membership(
    session: AsyncSession, group_id: uuid.UUID, user_id: uuid.UUID
) -> GroupMember | None:
    return await session.get(GroupMember, (group_id, user_id))


async def require_member(session: AsyncSession, group_id: uuid.UUID, user: User) -> GroupMember:
    """Membership of `user` in `group_id`. Non-members get 404 so groups can't be probed."""
    membership = await get_membership(session, group_id, user.id)
    if membership is None:
        raise not_found("Group not found")
    return membership


async def require_manager(session: AsyncSession, group_id: uuid.UUID, user: User) -> GroupMember:
    membership = await require_member(session, group_id, user)
    if membership.role not in (Role.OWNER, Role.ADMIN):
        raise forbidden("Only the group owner or admins can do this")
    return membership


async def require_list_access(
    session: AsyncSession, list_id: uuid.UUID, user: User
) -> ShoppingList:
    shopping_list = await session.get(ShoppingList, list_id)
    if (
        shopping_list is None
        or await get_membership(session, shopping_list.group_id, user.id) is None
    ):
        raise not_found("List not found")
    return shopping_list


async def require_item_access(
    session: AsyncSession, item_id: uuid.UUID, user: User
) -> tuple[ListItem, ShoppingList]:
    row = (
        await session.execute(
            select(ListItem, ShoppingList)
            .join(ShoppingList, ShoppingList.id == ListItem.list_id)
            .join(
                GroupMember,
                (GroupMember.group_id == ShoppingList.group_id) & (GroupMember.user_id == user.id),
            )
            .where(ListItem.id == item_id)
        )
    ).first()
    if row is None:
        raise not_found("Item not found")
    return row[0], row[1]
