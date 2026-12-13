# Team Allocation

A **Bolt** is one build pass over a piece of the work that ends in something running and checked (see `bolt-plan.md`). A **mob** is the group of people or agents that builds a Bolt together.

Inputs: `bolt-plan.md`; `inception/units-generation/unit-of-work.md`; `inception/practices-discovery/team-practices.md`. Team Formation was not part of this plan (mvp scope), so there is no multi-team Program Board.

| Bolt | Unit | Mob (builds) | Reviews and approves | Notes |
|---|---|---|---|---|
| B1 | u1-skeleton | AI developer | Owner (skeleton checkpoint, live LM Studio) | Owner confirms the models load in LM Studio |
| B2 | u3-ingestion-lifecycle | AI developer | Owner | Needs Docker Desktop for Testcontainers |
| B3 | u2-grounded-answering | AI developer | Owner | Threshold tuning uses logged scores from real runs |
| B4 | u4-access-operations | AI developer | Owner | — |
| B5 | u5-evaluation | AI developer | Owner | Owner runs the evaluation on the reference laptop |
| B6 | u6-release-docs | AI developer | Owner | Owner runs the release script and tags the release |

- **One mob, serial:** one Bolt at a time, because the Units share core classes and it is a solo build.
- **Owner's role at each checkpoint:** review the Bolt's changes, run the verification command (which needs LM Studio running on the laptop), and approve the squash-merge into `main`.
