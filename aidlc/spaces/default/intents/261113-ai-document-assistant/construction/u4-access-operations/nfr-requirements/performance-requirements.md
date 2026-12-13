# Performance Requirements: u4-access-operations

Sources: `inception/requirements-analysis/requirements.md` (NFR1, FR6.1), `construction/u4-access-operations/functional-design/functional-spec.md` (the request pipeline, WF-H) and `rules.md` (BR16.1, BR18.3, BR18.4), and `inception/contract-design/contract-summary.md` (C1 health).

This Unit sits in front of every request, so its main performance duty is to add nothing to the 15-second question budget (NFR1).

| ID | Requirement | Verified by |
|---|---|---|
| NFR1.11 | The request ID, the key check and the error renderer make no database call, no LM Studio call and no file read. A request answered `401` touches nothing behind the filter and answers in at most 50 ms at the 95th percentile in the test environment | Integration test with a stubbed gateway and a counting data source: zero calls for a `401`; 200 repeated `401` calls, p95 at most 50 ms |
| NFR1.12 | A health request with a fresh cached LM Studio result and a healthy database answers in at most 100 ms at the 95th percentile (BR18.3) | Integration test, 200 repeated calls against a stubbed gateway |
| NFR1.13 | A health request in the worst case, where both probes time out, answers in at most 2.5 seconds. The two probes run at the same time, so the delay is the longer of the two (`healthProbeTimeout`, default 2 s), never their sum (BR18.3, BR18.4) | Test with a database and a gateway that both hang: the answer is `503 DOWN` in at most 2.5 s |
| NFR1.14 | The documentation page, its files and the API description are served from the application's own files, with no call to another host while the page loads | Test with the network blocked: Swagger UI loads fully (see NFR2.6) |

Throughput is not a target: one owner and a few team members use the service (NFR6).
