import asyncio
import os
from collections.abc import AsyncIterator, Iterator
from pathlib import Path
from typing import Any

import pytest

# Configure before the app (and its cached settings) is imported.
os.environ.setdefault(
    "DATABASE_URL", "postgresql+asyncpg://shoplist:shoplist@localhost:5432/shoplist_test"
)
os.environ["DB_NULL_POOL"] = "true"
os.environ["JWT_SECRET"] = "test-secret-test-secret-test-secret"

import asyncpg  # noqa: E402
import httpx  # noqa: E402
from alembic import command  # noqa: E402
from alembic.config import Config  # noqa: E402

from app.main import app  # noqa: E402

BACKEND_DIR = Path(__file__).resolve().parent.parent
TABLES = (
    "preset_items, presets, list_items, shopping_lists, group_invites, group_members, "
    "groups, refresh_tokens, users"
)


def _raw_dsn() -> str:
    return os.environ["DATABASE_URL"].replace("postgresql+asyncpg://", "postgresql://")


async def _exec(sql: str) -> None:
    conn = await asyncpg.connect(_raw_dsn())
    try:
        await conn.execute(sql)
    finally:
        await conn.close()


@pytest.fixture(scope="session", autouse=True)
def migrated_db() -> Iterator[None]:
    """Run the real Alembic migrations once against a clean test database."""
    asyncio.run(_exec("DROP SCHEMA public CASCADE; CREATE SCHEMA public;"))
    cfg = Config(str(BACKEND_DIR / "alembic.ini"))
    cfg.set_main_option("script_location", str(BACKEND_DIR / "migrations"))
    command.upgrade(cfg, "head")
    yield


@pytest.fixture(autouse=True)
def clean_tables(migrated_db: None) -> Iterator[None]:
    asyncio.run(_exec(f"TRUNCATE {TABLES} CASCADE"))
    yield


@pytest.fixture
async def client() -> AsyncIterator[httpx.AsyncClient]:
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
        yield c


class UserCtx:
    def __init__(self, data: dict[str, Any]) -> None:
        self.data = data
        self.id: str = data["user"]["id"]
        self.access: str = data["access_token"]
        self.refresh: str = data["refresh_token"]
        self.headers = {"Authorization": f"Bearer {self.access}"}


async def register(client: httpx.AsyncClient, name: str) -> UserCtx:
    res = await client.post(
        "/auth/register",
        json={"email": f"{name}@example.com", "password": "password123", "display_name": name},
    )
    assert res.status_code == 201, res.text
    return UserCtx(res.json())


@pytest.fixture
def make_user(client: httpx.AsyncClient):
    async def _make(name: str) -> UserCtx:
        return await register(client, name)

    return _make


@pytest.fixture
def make_group(client: httpx.AsyncClient):
    """Create a group owned by `owner`, optionally adding `members` via an invite."""

    async def _make(owner: UserCtx, *members: UserCtx, name: str = "Home") -> dict[str, Any]:
        res = await client.post("/groups", json={"name": name}, headers=owner.headers)
        assert res.status_code == 201, res.text
        group = res.json()
        if members:
            inv = await client.post(
                f"/groups/{group['id']}/invites", json={}, headers=owner.headers
            )
            code = inv.json()["code"]
            for m in members:
                r = await client.post(f"/invites/{code}/accept", headers=m.headers)
                assert r.status_code == 200, r.text
        return group

    return _make


@pytest.fixture
def make_list(client: httpx.AsyncClient):
    async def _make(user: UserCtx, group_id: str, name: str = "Groceries") -> dict[str, Any]:
        res = await client.post(
            f"/groups/{group_id}/lists", json={"name": name}, headers=user.headers
        )
        assert res.status_code == 201, res.text
        return res.json()

    return _make
