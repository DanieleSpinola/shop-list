from functools import lru_cache

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Runtime configuration, read from environment variables (or a .env file)."""

    model_config = SettingsConfigDict(env_file=".env", extra="ignore")

    database_url: str = "postgresql+asyncpg://shoplist:shoplist@localhost:5432/shoplist"
    jwt_secret: str = Field(default="change-me-in-production", min_length=16)
    jwt_algorithm: str = "HS256"
    access_token_minutes: int = 15
    refresh_token_days: int = 30
    invite_default_hours: int = 24 * 7
    cors_origins: list[str] = []
    # Use NullPool (no connection reuse). Handy for tests that run several event loops.
    db_null_pool: bool = False


@lru_cache
def get_settings() -> Settings:
    return Settings()
