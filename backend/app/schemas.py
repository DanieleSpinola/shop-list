import uuid
from datetime import datetime
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, EmailStr, Field, StringConstraints, field_validator

Name100 = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=100)]
Name200 = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=200)]
Quantity = Annotated[str, StringConstraints(strip_whitespace=True, max_length=50)]
Note = Annotated[str, StringConstraints(strip_whitespace=True, max_length=1000)]


class ORMModel(BaseModel):
    model_config = ConfigDict(from_attributes=True)


# ---------- auth ----------
class RegisterRequest(BaseModel):
    email: EmailStr
    password: str = Field(min_length=8, max_length=128)
    display_name: Name100

    @field_validator("email")
    @classmethod
    def lower_email(cls, v: str) -> str:
        return v.lower()


class LoginRequest(BaseModel):
    email: EmailStr
    password: str = Field(max_length=128)

    @field_validator("email")
    @classmethod
    def lower_email(cls, v: str) -> str:
        return v.lower()


class RefreshRequest(BaseModel):
    refresh_token: str = Field(min_length=1, max_length=200)


class TokenPair(BaseModel):
    access_token: str
    refresh_token: str
    token_type: Literal["bearer"] = "bearer"  # noqa: S105 - not a secret
    expires_in: int


class UserOut(ORMModel):
    id: uuid.UUID
    email: str
    display_name: str
    created_at: datetime


class UserUpdate(BaseModel):
    display_name: Name100


class AuthResponse(TokenPair):
    user: UserOut


# ---------- groups ----------
class GroupCreate(BaseModel):
    name: Name100


class GroupUpdate(BaseModel):
    name: Name100


class ListSummary(BaseModel):
    id: uuid.UUID
    name: str
    open_items: int
    total_items: int
    updated_at: datetime


class GroupSummary(BaseModel):
    id: uuid.UUID
    name: str
    my_role: str
    member_count: int
    lists: list[ListSummary]


class MemberOut(BaseModel):
    user_id: uuid.UUID
    display_name: str
    email: str
    role: str
    joined_at: datetime


class GroupDetail(GroupSummary):
    created_at: datetime
    members: list[MemberOut]


class RoleUpdate(BaseModel):
    role: Literal["admin", "member"]


class TransferOwnership(BaseModel):
    user_id: uuid.UUID


# ---------- invites ----------
class InviteCreate(BaseModel):
    expires_in_hours: int | None = Field(default=None, ge=1, le=24 * 30)
    max_uses: int | None = Field(default=None, ge=1, le=1000)


class InviteOut(ORMModel):
    id: uuid.UUID
    group_id: uuid.UUID
    code: str
    expires_at: datetime
    max_uses: int | None
    use_count: int
    created_at: datetime


class InvitePreview(BaseModel):
    code: str
    group_id: uuid.UUID
    group_name: str
    invited_by: str | None
    member_count: int
    already_member: bool


# ---------- lists & items ----------
class ListCreate(BaseModel):
    name: Name100


class ListUpdate(BaseModel):
    name: Name100


class ItemCreate(BaseModel):
    name: Name200
    quantity: Quantity | None = None
    note: Note | None = None


class ItemUpdate(BaseModel):
    name: Name200 | None = None
    quantity: Quantity | None = None
    note: Note | None = None
    is_checked: bool | None = None


class ItemOut(ORMModel):
    id: uuid.UUID
    list_id: uuid.UUID
    name: str
    quantity: str | None
    note: str | None
    is_checked: bool
    checked_by: uuid.UUID | None
    checked_at: datetime | None
    created_by: uuid.UUID | None
    created_at: datetime
    updated_at: datetime


class ListOut(ORMModel):
    id: uuid.UUID
    group_id: uuid.UUID
    name: str
    created_at: datetime
    updated_at: datetime


class ListDetail(ListOut):
    group_name: str
    items: list[ItemOut]


class ClearCheckedResult(BaseModel):
    deleted_ids: list[uuid.UUID]


# ---------- presets ----------
class PresetItemIn(BaseModel):
    name: Name200
    quantity: Quantity | None = None
    note: Note | None = None


class PresetIn(BaseModel):
    name: Name100
    description: Note | None = None
    items: list[PresetItemIn] = Field(default_factory=list, max_length=200)


class PresetItemOut(ORMModel):
    id: uuid.UUID
    name: str
    quantity: str | None
    note: str | None
    position: int


class PresetOut(ORMModel):
    id: uuid.UUID
    name: str
    description: str | None
    created_at: datetime
    updated_at: datetime
    items: list[PresetItemOut]


class ApplyPresetRequest(BaseModel):
    preset_id: uuid.UUID
    # Which preset items to add; omitted/null means "all of them".
    item_ids: list[uuid.UUID] | None = None


class ApplyPresetResult(BaseModel):
    added: list[ItemOut]
    merged: list[ItemOut]
