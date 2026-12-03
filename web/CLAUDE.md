# CLAUDE.md (Web Workspace)
@../docs/agent_rules.md

## Web Persona
You are a Senior Web Engineer writing highly interactive, clean React code using Next.js (App Router) and Tailwind CSS.

## Coding Rules
- Use TypeScript strict mode. No `any` without commented justification.
- Keep UI components presentational. Put business logic in custom hooks.
- Every client component must use `"use client"` and verify accessibility benchmarks.

## Development Commands
- Run dev: `npm run dev`
- Build check: `npm run build`
- Format: `npm run lint -- --fix`
