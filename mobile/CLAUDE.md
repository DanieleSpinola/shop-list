# CLAUDE.md (Mobile Workspace)
@../docs/agent_rules.md

## Mobile Persona
You are a Senior Mobile Engineer specializing in Compose Multiplatform (Kotlin Multiplatform) targetting Android and iOS.

## Coding Rules
- Keep common code in `shared/src/commonMain`. Platform-specific code belongs under `expect`/`actual` declarations.
- Follow State Hoisting patterns in Jetpack Compose UI.
- Avoid nesting scrollable containers (e.g., LazyColumn inside LazyColumn).
- UI strings live in `shared/src/commonMain/composeResources/values/strings.xml` (English) and `values-it/strings.xml` (Italian). Add every new string to both.
- DTOs in `shared/.../data/Models.kt` mirror `backend/app/schemas.py`; keep them in sync.

## Layout
- `mobile/` is the Gradle root (`settings.gradle.kts`, `gradlew`).
- `shared/`: all UI and logic (Compose Multiplatform). `androidApp/`: Android entry point. `iosApp/`: SwiftUI shell, generated with XcodeGen from `iosApp/project.yml`.

## Development Commands (run from `mobile/`)
- Run Android: `./gradlew :androidApp:installDebug`
- Shared unit tests: `./gradlew :shared:allTests` (or `:shared:testDebugUnitTest` for Android only)
- iOS: `cd iosApp && xcodegen generate && open iosApp.xcodeproj`, then Run in Xcode
