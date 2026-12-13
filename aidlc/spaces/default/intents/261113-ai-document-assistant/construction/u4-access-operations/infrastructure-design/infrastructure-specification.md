# Infrastructure Specification: u4-access-operations

Sources: `construction/u4-access-operations/nfr-design/` (performance-design sections 2 and 3, security-design sections 4 to 8, scalability-design, reliability-design section 1, observability-design, logical-components), `construction/u4-access-operations/functional-design/functional-spec.md`, `inception/contract-design/contract-summary.md` (C1, C3), `inception/domain-design/components.md`, and the committed `docker-compose.yml`, `Dockerfile` and `.env.example` (u1 to u3).

u4 adds no service, container, volume, port or cloud resource. The stack stays as it is: Docker Compose on the owner's laptop with `app` and `db`, and LM Studio on the host. The changes are one extra database connection, two settings, and two checks on the Compose file.

## 1. Deployment

| Facet | Choice | Rationale |
|---|---|---|
| Compute model | Unchanged: one `app` container (Spring Boot) and one `db` container | u4 is code inside the same deployable (`unit-of-work.md` deployment model) |
| Networking, ingress | `app` publishes `127.0.0.1:8080:8080` only. `db` publishes no port | NFR7.16, BR16.7. The mapping is already in the file; u4 adds a test that keeps it there |
| Networking, egress | Unchanged: `app` reaches `db` on the Compose network and LM Studio at `host.docker.internal`. The health probe uses the same chat base URL as the gateway, so no new destination exists | NFR2.6: no new outbound client |
| Storage | None added. Health holds one LM Studio result in memory | The Unit persists nothing |
| Environments | Unchanged: the owner's laptop only | Team Deployment practice |
| Infrastructure as code | Unchanged: `docker-compose.yml`, `Dockerfile`, `.env` | Team Deployment practice |
| Sizing | `app` keeps `mem_limit: 1536m`. u4 adds an extra pool of one connection, at most four probe threads, and the springdoc library (a few megabytes of packaged files) | Well inside the budget set in u3's specification (about 300 MB headroom) |

## 2. Infrastructure services

| Service | Role | Configuration | Notes |
|---|---|---|---|
| PostgreSQL with pgvector (`db`) | database | Unchanged image and volume. Connections used by `app`: the main pool (default 10) plus one health connection plus Flyway at startup. PostgreSQL's default limit is 100 | NFR6.13. The health connection comes from a pool `DbProbe` owns (nfr-design performance-design section 3) |
| LM Studio (host) | model server | Unchanged. Health calls `GET /models` on the chat base URL at most once per `HEALTH_CACHE_TTL` | NFR6.12 |
| Log driver (`json-file`) | log store | Unchanged: `max-size: 10m`, `max-file: 3` | The request ID is added to each line; line count does not grow |

No cache, queue, search service, CDN, DNS or load balancer is added.

## 3. Settings and secrets

| Setting | Default | Where | Notes |
|---|---|---|---|
| `HEALTH_CACHE_TTL` | `10s` | `.env`, documented in `.env.example` | At least 1 s, checked at startup (logical-components) |
| `HEALTH_PROBE_TIMEOUT` | `2s` | `.env`, documented in `.env.example` | At least 100 ms, checked at startup |
| `API_KEY` | none | `.env` (unchanged) | Never committed; a blank value stops startup (u1 BR5.3) |

Both new settings are optional in `.env`: a missing value uses the default, because neither is a secret nor a host-specific value. `.env.example` gains one commented line for each, with the default shown. No Compose `environment:` entry is needed, since `env_file: .env` already passes every setting.

## 4. Compose checks added by this Unit

| Check | Fails when | Where it runs |
|---|---|---|
| The `app` service publishes only `127.0.0.1:8080:8080` | the mapping has no `127.0.0.1` address, or another port is published | a unit test that parses `docker-compose.yml` (NFR7.16) |
| The `db` service has no `ports` entry | any port is published | the same test |

## 5. What is deliberately not added

| Item | Why |
|---|---|
| A Compose `healthcheck` for `app` | The runtime image has no HTTP client tool, and adding one only for this would add a package to the image. The release script's smoke check (u6) calls the health endpoint instead |
| A reverse proxy or TLS | The port is bound to the local machine; the service is not exposed to a network (NFR7) |
| A metrics or tracing backend | Out of scope for v1 (observability-design section 6) |
| A second `app` replica | One owner, one laptop (scalability-design section 4) |
