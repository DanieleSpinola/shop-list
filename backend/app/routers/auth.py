from datetime import timedelta

from fastapi import APIRouter, HTTPException, status
from sqlalchemy import func, select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import get_settings
from app.deps import CurrentUser, SessionDep
from app.models import RefreshToken, User
from app.schemas import (
    AuthResponse,
    LoginRequest,
    RefreshRequest,
    RegisterRequest,
    TokenPair,
    UserOut,
    UserUpdate,
)
from app.security import (
    create_access_token,
    hash_password,
    hash_token,
    new_refresh_token,
    now_utc,
    verify_password,
)

router = APIRouter(tags=["auth"])


async def _issue_tokens(session: AsyncSession, user: User) -> TokenPair:
    access, expires_in = create_access_token(user.id)
    refresh = new_refresh_token()
    session.add(
        RefreshToken(
            user_id=user.id,
            token_hash=hash_token(refresh),
            expires_at=now_utc() + timedelta(days=get_settings().refresh_token_days),
        )
    )
    await session.commit()
    return TokenPair(access_token=access, refresh_token=refresh, expires_in=expires_in)


@router.post("/auth/register", response_model=AuthResponse, status_code=status.HTTP_201_CREATED)
async def register(body: RegisterRequest, session: SessionDep) -> AuthResponse:
    exists = await session.scalar(select(User.id).where(func.lower(User.email) == body.email))
    if exists is not None:
        raise HTTPException(status.HTTP_409_CONFLICT, "An account with this e-mail already exists")
    user = User(
        email=body.email,
        password_hash=hash_password(body.password),
        display_name=body.display_name,
    )
    session.add(user)
    try:
        await session.flush()
    except IntegrityError:  # concurrent registration with the same e-mail
        await session.rollback()
        raise HTTPException(
            status.HTTP_409_CONFLICT, "An account with this e-mail already exists"
        ) from None
    tokens = await _issue_tokens(session, user)
    await session.refresh(user)
    return AuthResponse(**tokens.model_dump(), user=UserOut.model_validate(user))


@router.post("/auth/login", response_model=AuthResponse)
async def login(body: LoginRequest, session: SessionDep) -> AuthResponse:
    user = await session.scalar(select(User).where(func.lower(User.email) == body.email))
    if not verify_password(body.password, user.password_hash if user else None) or user is None:
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Invalid e-mail or password")
    tokens = await _issue_tokens(session, user)
    return AuthResponse(**tokens.model_dump(), user=UserOut.model_validate(user))


@router.post("/auth/refresh", response_model=TokenPair)
async def refresh(body: RefreshRequest, session: SessionDep) -> TokenPair:
    invalid = HTTPException(status.HTTP_401_UNAUTHORIZED, "Invalid refresh token")
    token = await session.scalar(
        select(RefreshToken).where(RefreshToken.token_hash == hash_token(body.refresh_token))
    )
    if token is None:
        raise invalid
    now = now_utc()
    if token.revoked_at is not None:
        # A rotated token was used again: it may have been stolen. Log the user out everywhere.
        await session.execute(
            update(RefreshToken)
            .where(RefreshToken.user_id == token.user_id, RefreshToken.revoked_at.is_(None))
            .values(revoked_at=now)
        )
        await session.commit()
        raise invalid
    if token.expires_at <= now:
        raise invalid
    user = await session.get(User, token.user_id)
    if user is None:  # pragma: no cover - cascade delete removes tokens with the user
        raise invalid
    token.revoked_at = now
    return await _issue_tokens(session, user)


@router.post("/auth/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(body: RefreshRequest, session: SessionDep) -> None:
    await session.execute(
        update(RefreshToken)
        .where(
            RefreshToken.token_hash == hash_token(body.refresh_token),
            RefreshToken.revoked_at.is_(None),
        )
        .values(revoked_at=now_utc())
    )
    await session.commit()


@router.get("/me", response_model=UserOut)
async def me(user: CurrentUser) -> User:
    return user


@router.patch("/me", response_model=UserOut)
async def update_me(body: UserUpdate, user: CurrentUser, session: SessionDep) -> User:
    user.display_name = body.display_name
    await session.commit()
    return user
