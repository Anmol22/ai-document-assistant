# Scalability Design: u4-access-operations

Inputs: `nfr-requirements/scalability-requirements.md` (NFR6.12, NFR6.13), `nfr-requirements/tech-stack-decisions.md`, `functional-design/functional-spec.md` (WF-H) and `rules.md` (BR18.3, BR18.4).

The service is one container for one owner. This Unit adds no scaling mechanism. Its one concern is that the public health endpoint must not be a way to use up shared resources.

## 1. Single-flight probes (NFR6.12)

A small class, `SingleFlightProbe<T>` (package `operations`), is used for both probes.

- It holds one `CompletableFuture<T>` for the probe in flight.
- The first caller starts the probe on the probe's executor. Callers that arrive while it runs join the same future and share its result.
- When the probe ends, the future is cleared, so the next caller starts a new one.
- For LM Studio, a result is also kept with its time from a monotonic clock; a caller within `healthCacheTtl` gets it without a probe. The database has no cache window: it is probed whenever no probe is in flight.

So 100 health requests that arrive together cause one `SELECT 1` and at most one LM Studio request, and one connection of the health pool is in use.

Rule BR18.3 says the database is probed live on every call. This design reads "live" as "not from a cache": a call that arrives while a probe is already running shares that probe's result instead of starting another, and a call after it ends starts a new probe. This is a refinement of BR18.3's wording, not a change of behaviour a caller can see, and it is the accepted way to meet NFR6.12. (The same sharing sentence in BR18.3 was written for LM Studio; here it is applied to the database too.)

## 2. Where the limits are enforced

| Resource | Limit | By |
|---|---|---|
| Database connections used by health | exactly one, from a dedicated pool | the health pool (`performance-design.md` section 3) |
| LM Studio requests caused by health | one per `healthCacheTtl` | the cached result in section 1 |
| Threads used by probes | at most two per probe kind, no queue | fixed executors; a third concurrent attempt is refused and answers `DOWN` without waiting |
| Time any caller waits | `healthProbeTimeout` plus a short margin | the caller's own wait on the shared future |

## 3. Health never queues behind data traffic (NFR6.13)

The dedicated one-connection pool means a busy or exhausted main pool does not delay health. If the main pool is full, health still answers about the database truthfully, because the database itself is reachable. If the database is down, the health connection's `connectionTimeout` equals `healthProbeTimeout`, so the answer is `503 DOWN` in about two seconds.

## 4. What is not designed

No horizontal scaling, no load balancing, no auto-scaling and no data partitioning: the service is a single container and this Unit stores nothing.
