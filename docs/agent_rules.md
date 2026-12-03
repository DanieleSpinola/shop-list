# AGENT SYSTEM RULES & COMMUNICATIONS
This document establishes the communication rules for all Claude Code instances in this workspace.

## 1. Handshake Protocol
All coordination must be written to `.claude/handshake/` using structured JSON templates. 
- `to_[agent].json`: Instructs an agent with their next task payload.
- `from_[agent].json`: Contains execution logs, file changes, and blocking issues.

## 2. Database Modification Protocol (Strict)
If an agent believes a task requires a database schema change (adding/editing a column or table):
1. **Frontend Isolation:** Frontend agents are FORBIDDEN from touching `/backend/migrations/` or executing database alterations.
2. **Evaluation Protocol:**
   - Frontend writes modification proposal to `.claude/handshake/db_request.json`.
   - **Lead Vet:** Lead analyzes if client-side or alternative caching methods can satisfy the requirement.
   - **Backend Vet:** Backend Agent analyzes schema performance and normalization patterns.
3. **Approval Gate:** The Lead must present a consolidated proposal to the User. **NO code can be written, and NO migrations can run until the User responds "yes" in the terminal.**
