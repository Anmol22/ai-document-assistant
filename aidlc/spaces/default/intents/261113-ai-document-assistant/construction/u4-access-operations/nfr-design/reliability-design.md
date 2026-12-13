# Reliability Design: u4-access-operations

Inputs: `nfr-requirements/reliability-requirements.md` (NFR12.14 to NFR12.18), `nfr-requirements/tech-stack-decisions.md`, `functional-design/functional-spec.md` and `rules.md` (BR17.2, BR18.1, BR18.4, BR19.1, BR19.4), and `contract-summary.md` (C1, C2).

## 1. Probe bounds: what "in flight" means (NFR12.14)

Each probe is bounded by the work itself and not by a thread that is killed:

| Probe | The bound | Why it cannot hang |
|---|---|---|
| Database | One deadline for the whole probe (`performance-design.md` section 3): the health pool's `connectionTimeout` bounds the wait for the one connection, and the `SELECT 1` gets a query timeout of the time that remains (whole seconds, at least one). The driver's socket timeout is the same value plus one second as a last resort | Every wait has a limit, the pool is not the shared one, and the two waits cannot add up to more than `healthProbeTimeout` plus one second |
| LM Studio | A new gateway method, `isReachable(Duration timeout)`, an additive change to contract C3. It reuses the validated, allow-listed chat base URL and the existing no-redirect transport (`NoRedirectHttpClient`), joins the base URL with `/models` exactly as the gateway's SDK client does, and sets the timeout on that single request. It sends no body, never uses the chat slot and never uses the retry loop. The existing parameterless `isReachable()` stays for startup use | The timeout is on the HTTP request itself, and the project's rule that nothing leaves the allow-listed hosts is kept by using the same URL and transport |

A probe is "in flight" from the moment its future is created until the probe returns, fails, or its caller's wait runs out, whichever is first. If a caller's wait runs out (`healthProbeTimeout` plus 500 ms) the result is `DOWN`, the in-flight marker is cleared with a compare-and-set so only that same probe is cleared, and the underlying thread is interrupted. A thread that still ignores the interrupt is left to finish on its own: the executor for each probe kind has at most two threads and no queue, so at most two stuck probes can exist at a time. A third attempt while both are stuck is refused at once and answers `DOWN`, and one `WARN` line names the probe kind. This answers both worries in the review: a stuck probe is not joined forever, and a stuck probe cannot cause more than a fixed, small number of held resources.

## 2. Health never answers 500 (NFR12.15)

`HealthController` wraps the whole call in a `try`/`catch (Throwable)`. Any failure to run a probe, to read the result or to build the body becomes `DOWN` for that component. The controller then answers with the same body shape. The overall status is worked out from the two component statuses by one function (`DOWN` if the database is down; otherwise `DEGRADED` if LM Studio is down; otherwise `UP`), which has no inputs that can fail.

## 3. Request ID cleanup (NFR12.16)

`RequestIdFilter` puts the ID in the logging context in a `try` block and removes it in the matching `finally`, so a thrown exception, a `401` or a cancelled request all clean up. An asynchronous dispatch of the same request (the container may call the filter again) keeps the ID from the request attribute, not from the thread. Tests run two requests on the same thread in a row: the first failing, the second without an ID header.

## 4. A renderer that cannot fail (NFR12.17)

`ProblemRenderer` builds the body from constants and the request ID. Its serialization is a string builder with explicit escaping (the existing `problemJson` approach), not an object mapper, so there is no serializer to fail. The catch-all handler wraps its own work: if anything throws, it writes the constant `INTERNAL_ERROR` body with a fixed `requestId` placeholder and logs the class name.

## 5. LM Studio recovery shows without a restart (NFR12.18)

The cached LM Studio result carries its time from an injected monotonic clock (a `LongSupplier` of nanoseconds in the class; tests pass a fake). A request after `healthCacheTtl` runs a new probe, so a recovered LM Studio shows `UP` at the next request after the window ends: at most `healthCacheTtl` plus one probe, which is 12 seconds with the defaults. The test advances the fake clock instead of sleeping, so it takes no real time and cannot be flaky. A second test with the real clock and a short TTL (200 ms) proves the wiring.

## 6. Failure behaviour summary

| Failure | Behaviour |
|---|---|
| Database down | Health is `503 DOWN`; data endpoints fail as before |
| LM Studio down | Health is `503 DEGRADED`; the library can still be listed and cleared |
| Both probes hang | Health answers `503 DOWN` in about 2 s |
| Unexpected exception in a controller | `INTERNAL_ERROR` body, logged by class and frames, request ID kept |
| Rendering failure | Constant `INTERNAL_ERROR` body |
| Filter exception | The request ID is still cleared |

Backup, failover and replication: not applicable. This Unit stores nothing, and the backup of the shared database is the release script's job (u6).
