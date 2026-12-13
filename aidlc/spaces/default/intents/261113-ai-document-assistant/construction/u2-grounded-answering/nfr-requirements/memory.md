<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->
- 2026-11-15T10:50:00Z — folded the functional-design review's notes (readiness lookup, timeout bound, label grammar, NOT_FOUND match, score order, truncated replies, length unit) into these requirements, since that review was terminal and they are NFR-shaped.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->
- 2026-11-15T10:50:00Z — NFR sub-IDs continue u1's numbering (NFR1.4, NFR12.6...) so IDs stay unique across units.

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->
- 2026-11-15T10:50:00Z — relaxed_order iterative scan plus re-sort over strict_order; strict_order can still under-return on narrow filters.
- 2026-11-15T10:50:00Z — readiness via new DocumentLibrary methods rather than chunk presence; keeps status ownership in one component.

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
- 2026-11-15T10:50:00Z — whether LM Studio reports finish_reason reliably for qwen2.5-vl-7b; verify in code generation against the live server.
