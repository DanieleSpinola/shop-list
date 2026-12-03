# Shopping List — Product & Technical Spec

Status: **Approved** — schema approved by the user on 2026-12-03 (DB Verification Gate passed)
Last updated: 2026-12-03

## 1. Requirements
A user logs in and sees the shopping lists of every group they belong to. Within a group they can add/remove members (subject to role) and add/remove items on the group's lists.

## 2. Decisions
| Topic | Decision |
|---|---|
| First-pass scope | Backend (FastAPI) + Mobile (Compose Multiplatform). Web (Next.js) later, same API. |
| Mobile targets | Android + iOS, shared UI in `shared/src/commonMain` |
| Auth | Email + password; backend issues short-lived access JWT + rotating refresh token |
| Membership management | Owner/admins only |
| Joining a group | Invite link/code (no email sending required) |
| Lists per group | Multiple named lists |
| Items | Name, quantity (free text), note; checked off as bought (who/when); delete; "clear bought" action |
| Sync | Live updates via WebSocket per list |
| Deployment | Self-hosted Docker Compose (API + Postgres), arm64-compatible images |
| UI language | English + Italian, follows device language |
| Workflow | Built directly (not via swarm runner), following each workspace's CLAUDE.md rules |
| Cleanup | Remove leftover Expo files (`.expo/`, `expo-env.d.ts`) |
| Presets | Personal, private presets (e.g. "Cake") with items; applied to any list in the user's groups. On apply the user picks which items to add. An item already unchecked on the list (same name, case-insensitive) is not duplicated: quantities are merged. |
| Git | The user commits and pushes; Claude never commits |

## 3. Database schema (PostgreSQL, Alembic) — APPROVED
| Table | Columns | Notes |
|---|---|---|
| `users` | id UUID PK, email (unique, case-insensitive), password_hash (argon2), display_name, created_at | |
| `refresh_tokens` | id, user_id → users, token_hash, expires_at, revoked_at, created_at | Rotation + logout |
| `groups` | id, name, created_by → users, created_at | |
| `group_members` | group_id → groups, user_id → users (composite PK), role `owner`/`admin`/`member`, joined_at | Exactly one owner per group |
| `group_invites` | id, group_id → groups, code (unique, random), created_by, expires_at, max_uses (nullable), use_count, revoked_at | Created/revoked by owner/admins |
| `shopping_lists` | id, group_id → groups (cascade), name, created_by, created_at, updated_at | |
| `list_items` | id, list_id → shopping_lists (cascade), name, quantity (text), note, is_checked, checked_by → users, checked_at, created_by, created_at, updated_at | Index (list_id, is_checked) |
| `presets` | id, owner_id → users (cascade), name, description, created_at, updated_at | Private to owner |
| `preset_items` | id, preset_id → presets (cascade), name, quantity (text), note, position | Ordered by position |

## 4. Permission rules
- **Owner/admins:** add/remove members, create/revoke invites. An admin cannot remove the owner or another admin.
- **Leaving:** any member may leave; the owner must transfer ownership or delete the group first.
- **Lists & items:** every member may create, edit, check off and delete.
- **Roles:** admins can promote members to admin; only the owner can demote an admin.
- **Presets:** only visible to and editable by their owner; can be applied to any list in a group the owner belongs to.
- **Live updates:** WebSocket per list broadcasts item/list changes to connected members; connections authenticated with the access JWT and membership-checked.

## 5. Planned API surface (v1)
- `POST /auth/register`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout`, `GET /me`
- `GET/POST /groups`, `GET/PATCH/DELETE /groups/{id}`, `POST /groups/{id}/leave`, `POST /groups/{id}/transfer-ownership`
- `GET /groups/{id}/members`, `PATCH /groups/{id}/members/{userId}` (role), `DELETE /groups/{id}/members/{userId}`
- `POST /groups/{id}/invites`, `GET /groups/{id}/invites`, `DELETE /invites/{id}`, `POST /invites/{code}/accept`
- `GET/POST /groups/{id}/lists`, `PATCH/DELETE /lists/{id}`
- `GET/POST /lists/{id}/items`, `PATCH/DELETE /items/{id}`, `POST /lists/{id}/clear-checked`
- `GET/POST /presets`, `GET/PUT/DELETE /presets/{id}`, `POST /lists/{id}/apply-preset`
- `WS /ws/lists/{id}`

## 6. Quantity merge rule (applying presets)
Quantities are free text. When a preset item matches an unchecked list item by name (case-insensitive):
- both parse as `<number> [unit]` with the same unit (or both without unit) → numbers are summed: `2` + `3` = `5`, `200 g` + `100 g` = `300 g`, `1,5 kg` + `0.5 kg` = `2 kg`
- one side empty → the other side is kept
- otherwise → joined: `2` + `1 kg` = `2 + 1 kg`
The preset item's note is appended to the existing note if different.
