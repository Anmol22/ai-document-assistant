## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-15T06:04:59Z
**Iteration:** 2
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Critical | src/main/java/dev/docassistant/security/ApiKeyFilter.java > shouldNotFilter (and SecurityConfiguration > apiKeyFilter registration on /api/*) | The API key check can be bypassed. shouldNotFilter decides from the raw request URI, which still contains path parameters and doubled slashes, while the servlet container and Spring MVC route on the normalized path. I reproduced this with embedded Tomcat running this exact filter on /api/*, a key-less GET and the filter's 401 as the reference. /api/v1/documents returned 401. /api;x=1/v1/documents returned 200 and reached the servlet, so the filter let it through. //api/v1/documents also returned 200. Spring's PathPattern for /api/v1/documents/{id} matches /api;x=1/v1/documents/abc (matches=true), so a real controller would be reached with no key. Any caller on the host can then upload documents or ask questions without X-API-Key. The service has no other auth layer, and BR5.3 and NFR7.1 require every /api endpoint to be protected. ApiKeyFilterTest has no case for semicolon or double-slash paths, so the 105 passing unit tests do not catch it. | Make the filter fail closed. Drop the shouldNotFilter allow-skip and let the registration (/api/*) decide, or compute the path the way the container does (strip path parameters, collapse repeated slashes) before testing the prefix. Alternatively reject requests whose URI contains ';' or '//' with 400. Add ApiKeyFilterTest cases, plus one real-Tomcat test (@SpringBootTest with a random port), for /api;x=1/..., //api/..., an upper-case /API/... and a trailing-slash path. Each must get 401 without a key. | Resolved (reviewer) |
| R-02 | Minor | src/main/java/dev/docassistant/gateway/LmStudioModelGateway.java > clientOptions | The no-cloud-fallback guarantee covers only the configured base URL. HTTP redirect handling of the SDK's OkHttp client is not configured or tested, so a 3xx from an allow-listed host could in principle send the request, including document text, to a non-allow-listed host. LM Studio does not redirect, so this is hardening and not a current defect. | Disable redirect following in the gateway's HTTP client, or add a ModelGatewayTest case showing a redirect to a non-allow-listed host is not followed. | Resolved (reviewer) |
| R-03 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u1-skeleton/code-generation/code-summary.md > Deviations from the plan (BR2.4) | BR2.4 is only partly met. Empty chunks are dropped, but the per-document count of dropped chunks is not logged. The summary records this openly. The Docker image build and Compose stack were also never run, so the Dockerfile and docker-compose.yml are unverified until the live check. | Log the dropped-chunk count in the ingestion.embedded or ingestion.extracted line, or record the gap against the contract. Run the image build before the skeleton checkpoint. | Resolved (reviewer) |
| R-04 | Minor | src/main/java/dev/docassistant/gateway/NoRedirectHttpClient.java > close() | close() calls dispatcher().executorService().shutdown() and evictAll() but not cache or connection-pool shutdown on the executor. It is harmless for a singleton gateway, but the class is a hand-written SDK transport with no test beyond the redirect and flag cases. Timeouts, an IOException mapped to OpenAIIoException, and the dropped Authorization header are untested. | Add a small test for an IOException on connect and for the stripped Authorization header, or record the gap. This is not blocking. | New |
| R-05 | Minor | src/test/java/dev/docassistant/ApiKeyContainerIT.java | The trailing-slash case (/api/v1/documents/) and percent-encoded spellings that review 1 asked for are not in the IT. The filter fails closed, so there is no defect today. A later change that adds exempt paths could regress these cases unnoticed. | Add trailing-slash and %2e or %2F cases when u4 introduces exempt paths. | New |

> R-01 Reviewer note: ApiKeyFilter is now registered on /* and checks every request. u1 has an empty exempt set, so no path skips the key. If u4 adds exemptions, shouldNotFilter honours one only when the raw URI is plain (no ';', '%', backslash, doubled slash or dot segment) and the normalized path matches exactly. ApiKeyContainerIT runs real Tomcat on a random port. Without a key, /api;x=1/..., //api/..., /api/v1;x=1/..., /API/... and a wrong key all return 401. The same ;x=1 path with the key returns 404 from the controller, so the 401 is the key check and not Tomcat refusing the path.

> R-02 Reviewer note: The new NoRedirectHttpClient builds OkHttp with followRedirects(false) and followSslRedirects(false). ModelGatewayTest sends a 302 on chat and a 307 on embeddings pointing at another host. It asserts the other host got 0 requests and 0 bodies, and that the gateway raised ModelUnavailableException with no retry sleeps.

> R-03 Reviewer note: Ingestion now logs droppedEmptyChunks with the document id, and PageChunkerTest and LogSafetyIT cover it. The Docker image build and Compose run are still not run. code-summary.md records that gap openly, which is what the finding allowed.

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| .\mvnw.cmd verify (unit-scoped command 5 plus ApiKeyContainerIT) | BUILD SUCCESS. Failsafe: Tests run: 16, Failures: 0, Errors: 0, Skipped: 0. The surefire summary line was cut off by the Select-Object -Last 50 pipe, but the build exited 0. | Unit tests and all four ITs pass, including the new real-Tomcat bypass test. |
| scripts/verify-unit.ps1 | Not run, as instructed. It needs live LM Studio. | Pending for the owner's skeleton checkpoint. Not grounds for NOT-READY. |

### Summary

The auth bypass is closed by design: the key check now runs on every path with no exemptions in u1. A real-Tomcat test confirms it. Redirect following is off and tested, and the dropped-chunk count is logged. Only two minor test-coverage gaps remain. The Docker image build is still unrun and is a recorded gap.
