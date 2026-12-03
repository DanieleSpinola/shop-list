package com.shoplist.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// DTOs mirror the FastAPI schemas in backend/app/schemas.py (snake_case on the wire).

@Serializable
data class User(
    val id: String,
    val email: String,
    @SerialName("display_name") val displayName: String,
)

@Serializable
data class RegisterRequest(
    val email: String,
    val password: String,
    @SerialName("display_name") val displayName: String,
)

@Serializable
data class LoginRequest(val email: String, val password: String)

@Serializable
data class RefreshRequest(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class TokenPair(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
)

@Serializable
data class AuthResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    val user: User,
)

enum class Role { OWNER, ADMIN, MEMBER;
    val canManage: Boolean get() = this == OWNER || this == ADMIN

    companion object {
        fun parse(value: String): Role = entries.firstOrNull { it.name.equals(value, true) } ?: MEMBER
    }
}

@Serializable
data class ListSummary(
    val id: String,
    val name: String,
    @SerialName("open_items") val openItems: Int,
    @SerialName("total_items") val totalItems: Int,
)

@Serializable
data class GroupSummary(
    val id: String,
    val name: String,
    @SerialName("my_role") val myRoleRaw: String,
    @SerialName("member_count") val memberCount: Int,
    val lists: List<ListSummary>,
) {
    val myRole: Role get() = Role.parse(myRoleRaw)
}

@Serializable
data class Member(
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val displayName: String,
    val email: String,
    @SerialName("role") val roleRaw: String,
) {
    val role: Role get() = Role.parse(roleRaw)
}

@Serializable
data class GroupDetail(
    val id: String,
    val name: String,
    @SerialName("my_role") val myRoleRaw: String,
    @SerialName("member_count") val memberCount: Int,
    val lists: List<ListSummary>,
    val members: List<Member>,
) {
    val myRole: Role get() = Role.parse(myRoleRaw)
}

@Serializable
data class NameBody(val name: String)

@Serializable
data class RoleBody(val role: String)

@Serializable
data class TransferBody(@SerialName("user_id") val userId: String)

@Serializable
data class InviteCreate(
    @SerialName("expires_in_hours") val expiresInHours: Int? = null,
    @SerialName("max_uses") val maxUses: Int? = null,
)

@Serializable
data class Invite(
    val id: String,
    val code: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("max_uses") val maxUses: Int? = null,
    @SerialName("use_count") val useCount: Int,
)

@Serializable
data class InvitePreview(
    val code: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("group_name") val groupName: String,
    @SerialName("invited_by") val invitedBy: String? = null,
    @SerialName("member_count") val memberCount: Int,
    @SerialName("already_member") val alreadyMember: Boolean,
)

@Serializable
data class ShoppingList(
    val id: String,
    @SerialName("group_id") val groupId: String,
    val name: String,
)

@Serializable
data class ListDetail(
    val id: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("group_name") val groupName: String,
    val name: String,
    val items: List<Item>,
)

@Serializable
data class Item(
    val id: String,
    @SerialName("list_id") val listId: String,
    val name: String,
    val quantity: String? = null,
    val note: String? = null,
    @SerialName("is_checked") val isChecked: Boolean,
    @SerialName("checked_by") val checkedBy: String? = null,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class ItemCreate(val name: String, val quantity: String? = null, val note: String? = null)

/** PATCH body: only non-null fields are sent (Json is configured with explicitNulls = false). */
@Serializable
data class ItemUpdate(
    val name: String? = null,
    val quantity: String? = null,
    val note: String? = null,
    @SerialName("is_checked") val isChecked: Boolean? = null,
)

@Serializable
data class ClearCheckedResult(@SerialName("deleted_ids") val deletedIds: List<String>)

@Serializable
data class PresetItem(
    val id: String? = null,
    val name: String,
    val quantity: String? = null,
    val note: String? = null,
)

@Serializable
data class Preset(
    val id: String,
    val name: String,
    val description: String? = null,
    val items: List<PresetItem>,
)

@Serializable
data class PresetBody(
    val name: String,
    val description: String? = null,
    val items: List<PresetItem>,
)

@Serializable
data class ApplyPresetRequest(
    @SerialName("preset_id") val presetId: String,
    @SerialName("item_ids") val itemIds: List<String>? = null,
)

@Serializable
data class ApplyPresetResult(val added: List<Item>, val merged: List<Item>)

/** A message from `WS /ws/lists/{id}`. `data` is decoded by type in [ListSocket]. */
@Serializable
data class RawListEvent(val type: String, @SerialName("list_id") val listId: String, val data: JsonObject)

sealed interface ListEvent {
    data class ItemUpserted(val item: Item) : ListEvent
    data class ItemDeleted(val id: String) : ListEvent
    data class ItemsCleared(val ids: List<String>) : ListEvent
    data class Renamed(val name: String) : ListEvent
    data object ListDeleted : ListEvent
    /** (Re)connected: the client should reload to catch up on missed changes. */
    data object Connected : ListEvent
}
