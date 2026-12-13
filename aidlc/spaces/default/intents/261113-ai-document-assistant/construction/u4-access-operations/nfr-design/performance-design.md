# Performance Design: u4-access-operations

Inputs: `nfr-requirements/performance-requirements.md` (NFR1.11 to NFR1.14), `nfr-requirements/tech-stack-decisions.md`, `functional-design/functional-spec.md` (the request pipeline, WF-H), and `contract-summary.md` (C1 health).

## 1. Nothing in the pipeline does input or output (NFR1.11)

The request-ID step, the key check and the error renderer work on values already in memory:

- The configured key is turned into bytes once at startup. Each request compares byte arrays; it allocates no new key copy.
- The exemption list is an immutable set of exact paths plus one prefix string, built at startup. Checking it is a string comparison after the plain-address test.
- The `401` body is a fixed string built once per error code (title and detail never change). Only the `requestId` is inserted, so a rejected request writes one short response and nothing else.
- A request answered `401` never reaches the database pool, the gateway or the file system.

## 2. Health: fast when warm, bounded when not (NFR1.12, NFR1.13)

| Case | What happens | Time |
|---|---|---|
| LM Studio result is fresh, database healthy | The database probe runs (one `SELECT 1` on the health connection, section 3). The LM Studio status comes from memory | tens of milliseconds |
| LM Studio result is older than `healthCacheTtl` | One probe goes out through the gateway, at the same time as the database probe | the slower of the two probes |
| A probe hangs | Each probe has a hard limit of `healthProbeTimeout` (default 2 s). The two run at the same time, so the answer comes at about 2 s | at most 2.5 s |

The two probes run concurrently on two small, fixed, named executors (one per probe kind, at most two threads each, no queue). Concurrent running is why the worst case is the longer of the two probes and not their sum.

## 3. A dedicated health connection (NFR1.13, NFR6.13)

The database probe does not use the shared connection pool. A second pool, with exactly one connection, serves health only. It is a plain object owned by `DbProbe`, **not** a `DataSource` bean: Spring Boot's own data source backs off when the application declares any `DataSource` bean, so declaring one would put JDBC access and Flyway migrations onto the one-connection pool. The main data source stays the one Spring Boot builds from `spring.datasource.*`, and nothing in the code injects the health pool.

- `DbProbe` builds the pool in its constructor from Spring Boot's `DataSourceProperties` bean (the same URL, user and password as the main pool), so a database that is down is down for both. It closes the pool on shutdown.
- Settings: maximum size 1, minimum idle 1, pool name `health`, `connectionTimeout` equal to `healthProbeTimeout`, and `initializationFailTimeout` of -1 so that a database that is down at startup does not stop the service from starting (the main pool and Flyway already decide startup); the health pool then simply reports `DOWN` until it can connect.
- **One deadline.** The probe measures time from its start. The connection wait is limited by the pool's `connectionTimeout`, and the `SELECT 1` gets a query timeout of the time that remains, rounded up to whole seconds and never below one second (the driver counts in seconds). The whole probe therefore ends within `healthProbeTimeout` plus at most one second, and the caller's own wait is `healthProbeTimeout` plus 500 ms. A database that needs longer than `healthProbeTimeout` to answer a `SELECT 1` is reported `DOWN`; that is intended, and it is what NFR1.13's 2.5 second ceiling means.
- If data requests have used every connection of the main pool, health is not affected and still answers truthfully about the database.
- A startup test asserts that the main pool has its normal size, that Flyway and the repositories use it, and that the health pool has exactly one connection.

The cost is one extra database connection. PostgreSQL's default allows 100, and the service uses a pool of 10 by default, so this is negligible for one laptop.

## 4. Documentation page (NFR1.14)

Swagger UI's script, styles and icons are served from files packaged inside the application, so loading the page makes no call to another host. They are static resources and are cached by the browser with the library's own cache headers. The API description is generated once at first request and kept in memory.

## 5. What this Unit does not change

The answer budget of 15 seconds (NFR1) is not touched. The added steps are in-process and take microseconds, and the log pattern change only adds one field to each line.
