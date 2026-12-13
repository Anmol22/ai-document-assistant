## Review

**Verdict:** NOT-READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-15T02:35:59Z
**Iteration:** 1
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Critical | src/main/java/dev/docassistant/security/ApiKeyFilter.java > shouldNotFilter (and SecurityConfiguration > apiKeyFilter registration on /api/*) | The API key check can be bypassed. shouldNotFilter decides from the raw request URI, which still contains path parameters and doubled slashes, while the servlet container and Spring MVC route on the normalized path. I reproduced this with embedded Tomcat running this exact filter on /api/*, a key-less GET and the filter's 401 as the reference. /api/v1/documents returned 401. /api;x=1/v1/documents returned 200 and reached the servlet, so the filter let it through. //api/v1/documents also returned 200. Spring's PathPattern for /api/v1/documents/{id} matches /api;x=1/v1/documents/abc (matches=true), so a real controller would be reached with no key. Any caller on the host can then upload documents or ask questions without X-API-Key. The service has no other auth layer, and BR5.3 and NFR7.1 require every /api endpoint to be protected. ApiKeyFilterTest has no case for semicolon or double-slash paths, so the 105 passing unit tests do not catch it. | Make the filter fail closed. Drop the shouldNotFilter allow-skip and let the registration (/api/*) decide, or compute the path the way the container does (strip path parameters, collapse repeated slashes) before testing the prefix. Alternatively reject requests whose URI contains ';' or '//' with 400. Add ApiKeyFilterTest cases, plus one real-Tomcat test (@SpringBootTest with a random port), for /api;x=1/..., //api/..., an upper-case /API/... and a trailing-slash path. Each must get 401 without a key. | New |
| R-02 | Minor | src/main/java/dev/docassistant/gateway/LmStudioModelGateway.java > clientOptions | The no-cloud-fallback guarantee covers only the configured base URL. HTTP redirect handling of the SDK's OkHttp client is not configured or tested, so a 3xx from an allow-listed host could in principle send the request, including document text, to a non-allow-listed host. LM Studio does not redirect, so this is hardening and not a current defect. | Disable redirect following in the gateway's HTTP client, or add a ModelGatewayTest case showing a redirect to a non-allow-listed host is not followed. | New |
| R-03 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u1-skeleton/code-generation/code-summary.md > Deviations from the plan (BR2.4) | BR2.4 is only partly met. Empty chunks are dropped, but the per-document count of dropped chunks is not logged. The summary records this openly. The Docker image build and Compose stack were also never run, so the Dockerfile and docker-compose.yml are unverified until the live check. | Log the dropped-chunk count in the ingestion.embedded or ingestion.extracted line, or record the gap against the contract. Run the image build before the skeleton checkpoint. | New |

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| .\mvnw.cmd verify -Dtest=<14 unit classes> -Dit.test=KnowledgeIndexIT,DocumentFlowIT,LogSafetyIT | BUILD SUCCESS. Failsafe: 13 run, 0 failures, 0 errors, 0 skipped (KnowledgeIndexIT 6, LogSafetyIT 1, DocumentFlowIT the rest). JaCoCo check: "All coverage checks have been met" (80% line floor). Spotless clean on 68 files. | The suite is green, and LogSafetyIT shows no question or document text in the logs. The green result does not cover the auth bypass above, because no test sends a path with a path parameter or a double slash. |
| Probe: embedded Tomcat with ApiKeyFilter on /api/* (scratch program, not part of the project) | /api/v1/documents gives 401. /api;x=1/v1/documents gives 200. //api/v1/documents gives 200. /api/;x=1/documents gives 401. | Confirms the Critical finding. |
| Probe: Spring PathPattern match | /api;x=1/v1/documents/abc matches /api/v1/documents/{id} (true). //api/... does not (false). | A semicolon path would reach the controller. The double-slash path gets past the filter but is probably not routed to the controller. |
| traceability.json check | 62 of 62 upstream IDs covered, no duplicates, no extras, every target is an existing workspace file. | Pass. Whether each target fully implements its ID was only sampled. |
| scripts/verify-unit.ps1 (live LM Studio) | Not run. | Pending for the owner's skeleton checkpoint. Not a ground for NOT-READY. |

### Summary

The unit is well built and well tested: all tests pass, coverage is above the floor, the logs are clean, and the endpoint allow-list is sound. One Critical defect remains. ApiKeyFilter decides whether to skip authentication from the raw URI, so a path such as /api;x=1/v1/documents passes without a key, which breaks the single security control of the unit (BR5.3, NFR7.1). It needs a fix and a regression test before the skeleton can be accepted.
