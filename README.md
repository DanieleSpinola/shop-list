# Shopping List

Shared shopping lists for groups of people (family, flatmates, friends).
Sign in, see the lists of every group you belong to, add and tick off items together in real time,
and keep private **presets** (e.g. "Cake") that drop a whole set of items into any list.

| Part | Stack | Folder |
|---|---|---|
| API | FastAPI, PostgreSQL, SQLAlchemy 2.0 async, Alembic | `backend/` |
| Mobile app | Compose Multiplatform (Android + iOS), Ktor | `mobile/` |
| Web app | Next.js (planned, same API) | `web/` |

Product decisions, schema and API surface: [`docs/spec.md`](docs/spec.md).

## Features
- E-mail/password accounts (short-lived JWT + rotating refresh tokens, reuse detection).
- Groups with roles: **owner**, **admin**, **member**.
  - Owner/admins invite people (shareable code or `shoplist://join/<code>` link), remove members,
    promote members to admin. Only the owner can demote admins, remove admins, transfer ownership
    or delete the group.
- Several named lists per group. Every member can add, edit, tick off and delete items, and
  "clear bought".
- Live updates over WebSocket: changes appear instantly on everyone's phone.
- Personal presets. When applying one you pick which items to add; an item already on the list
  (not yet bought, same name) isn't duplicated, its quantity is summed instead
  (`2` + `4` → `6`, `200 g` + `100 g` → `300 g`, `2` + `1 kg` → `2 + 1 kg`).
- English and Italian UI (follows the device language).

## Run the server (Docker, e.g. on a Raspberry Pi)
```bash
cp .env.example .env          # set POSTGRES_PASSWORD and JWT_SECRET
docker compose up -d --build  # migrations run automatically on start
curl http://localhost:8000/health
```
API docs: `http://<host>:8000/docs`. Put the API behind HTTPS (Caddy/Traefik/nginx, WebSockets
enabled) before exposing it to the internet.

## Backend development
```bash
cd backend
poetry install
cp .env.example .env                 # points at a local Postgres
poetry run alembic upgrade head
poetry run uvicorn app.main:app --reload
# tests need a Postgres database; they run the real migrations against it
DATABASE_URL=postgresql+asyncpg://shoplist:shoplist@localhost:5432/shoplist_test poetry run pytest --cov
poetry run black . && poetry run ruff check .
```

## Mobile app
Open `mobile/` in Android Studio (with the Kotlin Multiplatform plugin) or use the command line:
```bash
cd mobile
./gradlew :androidApp:installDebug   # Android device/emulator
./gradlew :shared:allTests           # shared unit tests
```
iOS (needs Xcode and [XcodeGen](https://github.com/yonaskolb/XcodeGen)):
```bash
brew install xcodegen
cd mobile/iosApp && xcodegen generate && open iosApp.xcodeproj
```
On first launch enter the server address on the sign-in screen
(the Android emulator reaches your computer at `http://10.0.2.2:8000`; a phone on your Wi-Fi
uses e.g. `http://192.168.1.10:8000`).

## Repository conventions
See `CLAUDE.md` and `docs/agent_rules.md`. Database schema changes need the user's explicit
approval (DB Verification Gate) before any migration is written.
