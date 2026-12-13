# Reliability Requirements: u4-access-operations

Sources: `inception/requirements-analysis/requirements.md` (NFR12, FR6.1, FR6.2, FR6.4), `construction/u4-access-operations/functional-design/rules.md` (BR17.2, BR18.1, BR18.4, BR19.1, BR19.4) and `functional-spec.md`, and `inception/contract-design/contract-summary.md` (C1, C2).

| ID | Requirement | Verified by |
|---|---|---|
| NFR12.14 | Each health probe has a hard time limit (`healthProbeTimeout`, default 2 s) that this Unit enforces itself. It does not rely on the gateway's own timeouts, and the LM Studio probe never uses the gateway's one-at-a-time chat slot, so a running question can never make LM Studio look down and a probe can never delay a question (BR18.3, BR18.4) | Test: a gateway that hangs for 10 s is reported `DOWN` after 2 s; a question in progress does not change the probe result |
| NFR12.15 | A health request never answers `500`. A probe that fails, times out or throws makes that component `DOWN` and the answer still carries the full status body (BR18.4) | Test: each probe throwing each kind of exception returns `503` with the status body, never `500` |
| NFR12.16 | The request ID is removed from the logging context when a request ends, whether it succeeded, failed, was rejected with `401` or was cancelled, so no later request on the same thread starts with an old ID (BR17.2) | Test: run a failing request, then a request without an ID on the same thread, and assert the second line carries its own ID |
| NFR12.17 | Every failure leaves the service able to answer the next request. The central error renderer cannot itself throw: if building the body fails, it answers the fixed `INTERNAL_ERROR` body (BR19.1, BR19.4) | Test: a body that cannot be serialized still produces a `500` Problem Details answer |
| NFR12.18 | A change of LM Studio health is visible within `healthCacheTtl` (default 10 s) plus one probe (BR18.3). A recovered LM Studio shows `UP` without a restart | Test with a stub that goes down and comes back; the status follows within 12 s |

Availability targets: none beyond the single owner's laptop (NFR5 is not affected: this Unit persists nothing, so there is no backup or recovery requirement).
