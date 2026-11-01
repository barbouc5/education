# Repository Guidelines

## Project Structure & Module Organization
EduPilot is a multi-module platform: `EduPilot-test-web/` provides the Angular test-design UI; `EduPilot-web/` is a demonstration application under test; `EduPilot-ai/` implements the Spring Boot AI and Robot workflow; `EduPilot-backend/` provides application APIs. Robot Framework tests and environment configuration live in the repository's E2E/integration directories. Inspect the actual module tree before assuming paths or scripts exist. Keep production code, tests, and environment-specific configuration separate.

## Build, Test & Development Commands
Run commands from the relevant module. For Java, use `mvn test` (or `mvn -f EduPilot-ai/pom.xml test` from the root). For Angular, inspect each `package.json` and run its defined `npm run test:<suite>` scripts; do not invent script names. Use `docker compose ... config` to validate merged Compose files before starting services. Prefer targeted tests, then related contract and regression suites. Report exact commands and pass/fail counts. Cross-platform tooling matters: a Windows `node_modules` tree may contain an incompatible `esbuild` binary inside Linux sandboxes.

## Coding Style & Naming Conventions
Follow existing Java/Spring and TypeScript/Angular conventions in each module. Preserve formatting and naming patterns found in adjacent files. Keep controllers thin, validation server-side, and UI state explicit. Name Java tests `*Test.java` and follow existing Angular `*.spec-runner.ts` conventions where applicable. Check `git diff --check` before reporting completion.

## Testing Guidelines
Cover successful flows, stale content, wrong project/scenario/version, SHA-256 mismatches, authorization failures, retries, and idempotency. Preserve D6 deterministic design, V4 physical certification, and V11 publication boundaries. A passing unit test does not establish Docker or browser E2E success; report these separately.

## Commit & Pull Request Guidelines
Inspect `git log` for the repository's actual commit conventions before creating commits. Keep commits focused; describe scope, linked issue, affected modules, tests run, and any remaining local verification. Include UI screenshots when behavior changes. Do not commit automatically unless requested.

## Security, Configuration & Agent Workflow
Never print, regenerate, or commit secrets. Do not infer approval from a DRAFT status or browser storage: reuse only server-verified persisted business audits matching project, scenario, version, and content hash. Do not bypass V4 certification or trigger publication/execution implicitly. Codex should perform all feasible analysis, fixes, and tests in its sandbox; give the user minimal, sequential PowerShell commands for checks requiring their local Docker environment. Do not rebuild images, restart containers, alter databases, or perform destructive operations without explicit approval. Summarize changed files, tests, limitations, and next steps.
