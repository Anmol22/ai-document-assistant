# Logical Components: u4-access-operations

Inputs: `nfr-requirements/` (all six files), `functional-design/functional-spec.md`, `inception/domain-design/components.md` (AccessControl, Operations, ModelGateway) and `contract-summary.md` (C1, C2, C3).

The two catalogue components, AccessControl and Operations, are packages `security` and `operations` of the one service. This Unit's logical parts, with where each NFR pattern applies:

| Part | Package | Role | NFR patterns applied |
|---|---|---|---|
| `RequestIdFilter` | operations | Take or generate the ID, set header and logging context, clear it at the end | NFR7.15, NFR8.16, NFR8.17, NFR12.16 |
| `ApiKeyFilter` | security | Check the key in constant time; answer `401` | NFR7.10, NFR7.12, NFR8.21 |
| `ExemptionPolicy` | security | The five-entry list and the method and plain-address tests | NFR7.10, NFR7.11 |
| `ProblemRenderer` | operations | One renderer for filters and controllers | NFR7.17, NFR12.17 |
| `ProblemHandler` | operations | The controller advice: catalogue codes, `NOT_FOUND`, `METHOD_NOT_ALLOWED`, catch-all | NFR7.17, NFR8.19, NFR12.17 |
| `HealthController` | operations | The one `/actuator/health` mapping and its body. Calls the two probes and the aggregator directly; no Actuator, no `HealthEndpoint` bean (security-design section 4) | NFR7.14, NFR12.15 |
| `HealthStatusAggregator` | operations | `DOWN`, `DEGRADED` or `UP` from two statuses | NFR12.15 |
| `DbProbe` | operations | Owns a one-connection pool built from `DataSourceProperties` as a plain object, not a `DataSource` bean; closes it on shutdown; one deadline for connection wait and `SELECT 1` | NFR1.13, NFR6.13, NFR12.14 |
| `LmStudioProbe` | operations | Calls the gateway's time-limited reachability method; keeps the cached result | NFR6.12, NFR12.14, NFR12.18 |
| `SingleFlightProbe` | operations | One probe in flight; callers share it; bounded executor | NFR6.12, NFR12.14 |
| `HealthTransitionLogger` | operations | Logs a status change once | NFR8.20 |
| `ApiDocsConfiguration` | operations | springdoc settings and the `X-API-Key` scheme | NFR7.13, NFR2.6 |
| `HealthProperties` | operations | `HEALTH_CACHE_TTL`, `HEALTH_PROBE_TIMEOUT`, typed and validated at startup | NFR12.18 |
| `ModelGateway.isReachable(Duration)` | gateway | New additive method (contract C3): the validated chat base URL and the no-redirect transport, one request with its own timeout, no chat slot, no retry | NFR12.14, NFR2.6 |

`HealthProperties` validation: both values must be positive, the timeout at least 100 ms and the cache window at least 1 s; otherwise startup fails with an error naming the setting.

## Dependencies

```mermaid
flowchart TD
    RID[RequestIdFilter] --> PR[ProblemRenderer]
    AK[ApiKeyFilter] --> EX[ExemptionPolicy]
    AK --> PR
    PH[ProblemHandler] --> PR
    HC[HealthController] --> HA[HealthStatusAggregator]
    HC --> DB[DbProbe]
    HC --> LM[LmStudioProbe]
    DB --> SF[SingleFlightProbe]
    LM --> SF
    LM --> GW[gateway: ModelGateway]
    HC --> HT[HealthTransitionLogger]
```
<!-- Text fallback: the request-ID filter, the key filter and the error handler all use the shared problem renderer; the key filter also uses the exemption policy. The health controller uses the aggregator, the database probe, the LM Studio probe and the transition logger. Both probes use the single-flight helper, and the LM Studio probe calls the model gateway. -->

`operations` depends on `gateway` only through `ModelGateway`, as `components.md` says. `security` depends on nothing but `operations` for rendering. Only `gateway` references model client types, so the architecture test stays green.

## Failure domains and blast radius

| Part fails | Effect | Contained by |
|---|---|---|
| Health pool exhausted or database down | Health reports `DOWN` | Separate pool; data endpoints use the main pool |
| LM Studio down | Health reports `DEGRADED` | Probe is time-limited and does not touch the chat slot |
| A probe thread hangs | At most two stuck threads per probe kind | Fixed small executors; a third attempt answers `DOWN` |
| Renderer fails | Constant `INTERNAL_ERROR` body | Fallback constant |
| Request-ID filter fails | The request still gets a generated ID and cleanup runs | `finally` block |
| Key filter misconfigured | Fails closed: everything needs the key | Exact list, test comparing the five entries |

## Shared resources

One extra database connection (the health pool), two small fixed executors (at most four threads), the log output, and the in-memory exemption list and LM Studio result. No file, port or secret is added.
