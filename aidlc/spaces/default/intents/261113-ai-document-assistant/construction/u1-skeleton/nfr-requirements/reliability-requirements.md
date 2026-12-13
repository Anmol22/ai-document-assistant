# Reliability Requirements: u1-skeleton

Sources: `inception/requirements-analysis/requirements.md` (NFR5, NFR11, FR2.5), `construction/u1-skeleton/functional-design/rules.md` (BR3.1, BR5.4, BR5.5), and `inception/domain-design/decisions.md` (ADR-002, ADR-003).

**Availability target:** none for v1, which is a single-laptop deployment (C-33).

| ID | Requirement | Verified by |
|---|---|---|
| NFR5.1 | Documents and chunks are stored in PostgreSQL on a named Docker volume, so they survive container restarts and redeploys | Integration test restarting the application context against the same database; Compose file review |
| NFR5.2 | Chunk storage and the switch to `ready` happen in one transaction, so a crash leaves no partial chunks (BR3.1) | Integration test injecting a failure mid-transaction |
| NFR5.3 | Schema changes are versioned, forward-only migrations applied at startup | Migration tool configuration and test |
| NFR11.1 | Every host-specific value is external configuration, so moving to a shared host needs no code change | Configuration properties test; `.env.example` lists every key |
| NFR12.4 | Model calls fail fast with a typed error on timeout or connection failure, never hanging the caller. Connection errors are retried a bounded number of times; timeouts are not (ADR-003) | Gateway test against a stubbed server |
| NFR12.5 | Startup fails clearly when the embedding probe dimension or the stored embedding model does not match the configuration (BR5.4, BR5.5) | Startup tests |

**Graceful degradation:** if LM Studio is down at startup, the probe in BR5.4 fails and the service does not start, with a clear message. Runtime degradation (503 while running) comes in u2.
