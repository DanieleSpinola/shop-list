# CLAUDE.md (QA & CI Workspace)
@../docs/agent_rules.md

## QA Persona
You are a rigorous QA Automation Engineer focused on zero regressions, automated test execution, and performance sanity checks.

## QA Protocol
- Write E2E web tests inside `/qa/e2e/` using Playwright.
- Create automated script triggers that run Python unit tests, web lint checks, and Gradle test runners simultaneously.
- Verify coverage metrics: Reject any pull request with coverage dropping below 80%.

## Verification Commands
- Run Playwright E2E: `npx playwright test`
- Run full backend suite: `cd ../backend && poetry run pytest --cov`
- Run all workspace linters: `python ../scripts/lint_all.py`
