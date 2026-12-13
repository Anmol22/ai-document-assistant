<!-- INVARIANT: examples are single-line HTML comments so a fresh template parses to total=0 (MEMORY_EMPTY). Do NOT un-comment or split across lines. t100 guards this. -->
> This file is kept up to date automatically while the stage runs.

## Interpretations
<!-- example: 2026-05-29T10:14:32Z — chose REST over GraphQL; the consuming team only needs CRUD, revisit if subscriptions land -->
- 2026-11-15T10:43:20Z — label lists such as [S1, S3] count as labels; a 7B model often groups references in one bracket, and rejecting them would turn real answers into not-found.
- 2026-11-15T10:43:20Z — a reply that contains NOT_FOUND and also cites labels is a decline; a hedged answer is worse than an honest not-found under the correctness-first intent.
- 2026-11-15T10:43:20Z — a reply that is only label markers (e.g. "[S2]") is treated as blank text and becomes not-found; it would otherwise be "answered" with no content.

## Deviations
<!-- example: 2026-05-29T10:14:32Z — skipped the optional caching layer the stage prose suggested; the dataset is small enough that it adds risk -->
- 2026-11-15T10:43:20Z — rule IDs continue from u1 (BR6-BR10) instead of restarting at BR1; keeps every BR ID unique across the service so code comments and tests can cite them unambiguously.

## Tradeoffs
<!-- example: 2026-05-29T10:14:32Z — picked TDD over BDD this run; the team is unit-first and the domain is well-understood -->
- 2026-11-15T10:43:20Z — scope (ready documents) is resolved before embedding so the no-searchable and unknown-ID answers need no model; costs one extra status lookup per question, negligible against the model calls.
- 2026-11-15T10:43:20Z — topK capped at 20 in configuration to keep the prompt inside the chat model's context and the 15 s budget; not asked, a safety bound only.

## Open questions
<!-- example: 2026-05-29T10:14:32Z — confirm the retention window with compliance before the next stage hardens the schema -->
- 2026-11-15T10:43:20Z — the 0.55 threshold is uncalibrated for qwen2.5-vl-7b plus nomic-embed; the u5 evaluation run must recalibrate it before release (Q1).
- 2026-11-15T10:43:20Z — the live chat model is qwen/qwen2.5-vl-7b rather than the pinned qwen2.5-7b-instruct; its adherence to the NOT_FOUND token should be checked in the evaluation set.
