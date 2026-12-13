## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-15T01:28:56Z
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u1-skeleton/functional-design/functional-spec.md > WF3 step 6; entities.md > Document.failureReason | WF3 step 6 sets status failed with "a generic reason". The Document entity says failureReason is present if and only if status = failed. Its only allowed values are NO_EXTRACTABLE_TEXT, UNREADABLE_PDF, EMBEDDING_UNAVAILABLE and INTERRUPTED, and none is generic. A developer must either invent a value or break the constraint. | Pick one of two fixes. Name the exact value the skeleton stores on every failure, for example UNREADABLE_PDF or a new enum value. Or make failureReason optional in u1 and state that the iff constraint starts in u3. | New |
| R-02 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u1-skeleton/functional-design/rules.md > BR2.2 and BR2.3; functional-spec.md > WF3 step 3 | The chunking loop has no progress guarantee. The next chunk starts chunkOverlap (150) characters before the previous cut, and the cut can be the last paragraph or sentence boundary at or before chunkSize. If that boundary falls at or before character 150 of the chunk, the next start is at or before the current start and the loop never advances. BR2.2 and the Chunk.text constraint also disagree: the cut is "at or before chunkSize", but the constraint says "chunkSize plus a boundary allowance". | Add a minimum-advance rule. For example, ignore boundaries at or before chunkOverlap plus a minimum step, so the next start is strictly greater than the current start. Also settle the length bound in BR2.2 and the Chunk.text constraint. Add a test-first case with an early paragraph break. | New |
| R-03 | Minor | functional-spec.md > WF4 step 2 | The status response lists ID, file name, status, page count and upload time. The C1 Document schema also carries the nullable failureReason, so a failed document would not show why. | Add failureReason to the WF4 response fields. | New |
| R-04 | Minor | functional-spec.md > WF5; rules.md > BR4.1 | WF5 does not say what happens if a gateway call fails, or if retrieval returns zero chunks. LLM_UNAVAILABLE and not-found belong to u2, but the skeleton behaviour is undefined: an empty prompt could go to the chat model. | State the interim behaviour. For example, a gateway failure surfaces a typed exception, and zero chunks skips the chat call. Name u2 as the owner of the final behaviour. | New |
| R-05 | Minor | rules.md > BR5.3; functional-spec.md > WF1 | The second half of BR5.3 says data endpoints reject requests without the matching X-API-Key. No workflow step covers that, no U1 acceptance criterion maps to it (AC4.2.3 is startup only), and the UNAUTHORIZED error code is owned by u4. The rule has no home in u1. | Split BR5.3 into a startup part (u1) and a request-time part. Say explicitly whether the request-time part is deferred to u4. | New |
| R-06 | Minor | functional-spec.md > WF3 step 3; rules.md > BR2.4 | If every chunk is dropped as empty or whitespace-only, WF3 still sets the document ready with zero chunks and a page count. That is a ready document that can never answer. | State that the skeleton accepts this and u3 adds NO_EXTRACTABLE_TEXT, or add a skeleton guard. | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| None declared | n/a | Manual check: all 17 upstream ACs for US1.1, US2.1, US2.2, US4.2, US4.3 and US5.6 are covered in traceability.json. Every BR target exists in rules.md. BR3.2 and BR5.5 are the only reverse entries and are justified. |

### Summary

The design is mostly implementable. The traceability coverage is complete and the boundaries match the shared contracts. Two Major gaps remain: the generic failure reason contradicts the entity constraint, and the chunking overlap rule has no progress guarantee. Neither blocks READY (2 Major or fewer), but both should be fixed before code generation.
