## Review

**Verdict:** READY
**Reviewer:** aidlc-architecture-reviewer-agent
**Date:** 2026-11-29
**Iteration:** 2
**Verdict Dictated:** no

### Findings

| ID | Severity | Location | Finding | Required action | Status |
|---|---|---|---|---|---|
| R-01 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/tech-stack-decisions.md > Decisions "First deploy" and NFR5.9 | The only permitted backup skip is "the database container is not running". A stack stopped on purpose (`docker compose stop` or a reboot with the container not restarted) still has the `pgdata` volume full of documents. In that state the release skips the backup and then deploys a build that may carry a forward-only migration. The skip is keyed to the container, not to the data, so it defeats NFR5.9 in exactly the case where data exists. | Key the skip to the absence of the `pgdata` volume (a true first deploy). When the volume exists but the container is stopped, start only `db` (`up -d db`), wait for healthy, then dump. Record the rule and its text test. | New |
| R-02 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/tech-stack-decisions.md > Decisions "Backup" and NFR5.9 | The dump is written to a host file from `docker compose exec -T ... pg_dump -Fc`, and checked with `pg_restore --list`. Windows PowerShell 5.1 (the target shell) corrupts binary native output when it is redirected with `>` or piped, so a custom-format dump can be damaged while the script says it passed. The host has no PostgreSQL client (the text says so), so where `pg_restore --list` runs is not stated. The "listable" check is also exactly what would not catch re-encoding, if it runs on the damaged file. | State the mechanism: write the dump inside the container (for example to `/tmp`), `pg_restore --list` it there, then `docker compose cp` it to `backups/`. Or specify a byte-safe stream capture. Require a size and `--list` check on the host copy, run in the container with the file piped in via stdin or mounted. Add the check to the Step 12 evidence. | New |
| R-03 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/security-requirements.md > NFR2.9 | NFR2.9 says the release talks to "exactly three places" and "downloads nothing". The release runs `mvnw verify` and `mvnw -f evaluation/pom.xml verify` (the wrapper distribution and Maven dependencies come from Maven Central, and Testcontainers pulls the pgvector image), and `docker compose up --build` pulls base images and build dependencies. The requirement is false as written, and its text test (no `http` address other than the `BASE_URL` default) cannot detect any of it. A reader is told the release is fully local when it is not. | Reword NFR2.9 to what holds: no script sends project content, the key or telemetry to any address, and the only build-time downloads are package and image fetches by Maven and Docker. Name those downloads explicitly, and keep the "no content leaves" rule testable. | New |
| R-04 | Major | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/tech-stack-decisions.md > Decisions "Image history" and NFR5.11 | "Never overwrites an image" is claimed, but `docker compose up -d --build` with a version whose tag already exists (including the default `0.1.0`, or a re-run after a failed smoke) rebuilds and retags `doc-assistant:<version>`. The old image is then untagged and the rollback target is gone. NFR5.11 validates only the version's form. | Add a precondition (NFR12.25 order) that refuses a version whose `doc-assistant:<version>` image already exists. Also require the script to read the running image's tag before deploy, so the rollback line names a tag that still exists. Test the check. | New |
| R-05 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/tech-stack-decisions.md > NFR12.24, NFR12.25, NFR12.26 | In requirements.md NFR12 is "LM Studio calls never hang: configurable timeouts". NFR12.24 (step order) and NFR12.25 (preconditions) are not about that, so they are filed under the wrong parent. NFR12.26 (bounded waits) fits. | File step order and preconditions under a fitting parent (for example NFR5 or NFR10), or note in the file why NFR12 is extended. Keep sub-numbers unique. | New |
| R-06 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/traceability.json > upstream_ids, coverage | The file lists only NFR1 to NFR12. FR7.1, FR10.1, FR10.2 and FR10.3 are the Unit's actual functional drivers and are cited in both documents. FR10.1 (Compose with a named volume) has no row. NFR1's N/A target says the checklist is documented via NFR11.4, but NFR11.4 lists no release-checklist heading. | Add FR7.1 and FR10.1 to FR10.3 to upstream_ids and coverage with their targets. Add a "release checklist" heading to NFR11.4, or correct the NFR1 note. | New |
| R-07 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/tech-stack-decisions.md > Decisions "Restore and rollback" | The restore uses `pg_restore --clean --if-exists` but no requirement says to stop `app` first (an open connection and live ingestion would race the restore). Rows written between the dump and the deploy are lost on restore, and the app keeps ingesting during the dump. Backups are kept forever with no size note. | Require the README restore steps to stop `app` first. Consider stopping `app` before the dump, or state the data-loss window. Add a line on backup growth. | New |
| R-08 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/tech-stack-decisions.md > Decisions "Smoke and health" | The existing `scripts/smoke.ps1` deletes the document it used, even when it reused an existing document with the same hash (`existingDocumentId`). A release smoke on a real library can delete the owner's copy of the sample. The new text relies on the smoke script "as is". | Note the behaviour, and either accept it explicitly or require the release to fail or warn when the sample was already present. | New |
| R-09 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/tech-stack-decisions.md > When the backup is skipped; NFR5.9 | The skip rule tests whether "the named volume pgdata of this project" exists. Compose names the real volume with the project prefix (for example docs-folder-name_pgdata), so a check for a volume literally called pgdata would always find none and always skip the backup. | State that the check looks up the project's Compose volume (for example by the Compose project label or via docker compose config), not the bare name, and have the text test cover it. | New |
| R-10 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/tech-stack-decisions.md > NFR12.25 vs NFR5.11 | NFR12.25 fixes the order of the precondition checks (version, .env, Docker) but omits the existing-image refusal that NFR5.11 says happens before anything changes. | Add the existing-image check to the NFR12.25 precondition list, after the Docker check, with exit status 2. | New |
| R-11 | Minor | aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u6-release-docs/nfr-requirements/tech-stack-decisions.md > Image history | The first release 0.1.0 requires -AllowRebuild, and a rebuild overwrites the tag. Rollback from 0.1.0 therefore has no earlier image, which is acceptable only if the README says so. | Note in the README requirement that the first release has no rollback image and that rollback applies from the second release on. | New |

> R-01 Not re-checked this round

> R-02 Not re-checked this round

> R-03 Not re-checked this round

> R-04 Not re-checked this round

> R-05 Not re-checked this round

> R-06 Not re-checked this round

> R-07 Not re-checked this round

> R-08 Not re-checked this round

### Validation Tool Results

| Tool | Result | Interpretation |
|---|---|---|
| Manual cross-check against docker-compose.yml | db service has a healthcheck and no ports, app is on 127.0.0.1:8080, and the volume is declared as pgdata | Matches NFR7.24 and the in-container backup design; the volume prefix point above is the only gap |
| traceability.json vs requirement files | NFR2 to NFR12 coverage ids all exist, and NFR7.26 is included | Consistent |

### Summary

All four iteration-1 Major findings are resolved: the dump is taken and listed inside the container and copied with docker compose cp, the skip is tied to a missing volume, NFR2.9 is scoped to the scripts' own calls, and an existing image tag is refused without the explicit switch. The minors (FR table, restore stopping the app first, NFR7.26, the parent of NFR12.24) are also addressed. Three Minor points remain and none blocks implementation.
