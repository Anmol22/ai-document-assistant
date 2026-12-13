# Scalability Requirements: u4-access-operations

Sources: `inception/requirements-analysis/requirements.md` (NFR6, FR6.1), `construction/u4-access-operations/functional-design/rules.md` (BR18.3, BR18.4) and `functional-spec.md` (WF-H), and `inception/contract-design/contract-summary.md` (C1 health).

The service has one owner and a few team members, so this Unit adds no scaling feature. Its one capacity concern is the health endpoint, which is public and shares the database connection pool with the data endpoints.

| ID | Requirement | Verified by |
|---|---|---|
| NFR6.12 | However many health requests arrive together, at most one database probe and at most one LM Studio probe are in flight at any moment. Callers that arrive while a probe runs wait for it and share its result. A burst of health calls therefore holds at most one pool connection and causes at most one LM Studio request per cache window (BR18.3) | Test with 100 simultaneous health calls against counting stubs: the database stub is called once per burst, the gateway stub at most once, and the pool never loses more than one connection |
| NFR6.13 | The health endpoint never queues behind data requests for the database. Its probe uses its own short timeout (`healthProbeTimeout`) and gives up rather than wait for a pool connection | Test with the pool exhausted by data requests: health answers `503 DOWN` within 2.5 s |

No data-growth, scaling-trigger or capacity requirement applies: this Unit stores nothing.
