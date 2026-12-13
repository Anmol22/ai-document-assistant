# External Dependency Map

A **Bolt** is one build pass over a piece of the work that ends in something running and checked (see `bolt-plan.md`).

Inputs: `bolt-plan.md`; `ideation/feasibility/raid-log.md` (D1–D5); `inception/contract-design/contract-summary.md` (C5, open questions). The work is otherwise AI-contained, with no external teams, approvals or data feeds.

| Dependency | Owner | Lead time | Consumed by | If it slips |
|---|---|---|---|---|
| LM Studio running on the laptop with the server enabled | Owner | Minutes | B1 (verification), B3, B5, every smoke check | Unit tests still run (LM Studio is faked). Only live verification waits |
| Chat model (leaning Qwen2.5-7B-Instruct, 4-bit) loaded | Owner | Download time | B1, B3, B5 | Fall back to a smaller chat model (R8). The latency target is re-measured in B5 |
| Embedding model (leaning nomic-embed-text-v1.5, 768 dimensions) loaded and pinned | Owner | Download time | B1 (fixes the vector column), all later Bolts | B1 cannot finalise its migration until it is pinned. Changing it later requires re-embedding |
| Docker Desktop on Windows | Owner | Installed | Every Bolt (Testcontainers, Compose) | Integration tests and the stack cannot run. Unit tests still run |
| Git repository initialised with `main` | Owner | Minutes | Before B1 (Construction worktrees need it) | Construction cannot start |
| Private GitHub remote | Owner | Minutes | After B1 (backup) | No blocker. Backups wait |
| Public sample PDFs with open licences | AI developer (selection), owner (approval) | Hours | B1 (one PDF), B2 (fixture PDFs), B5 (evaluation set) | Use generated PDFs for fixtures. The evaluation waits for real samples |
| Open-weight model licences that permit internal use | Owner | Check at pin time | B1 | Choose a different model |
