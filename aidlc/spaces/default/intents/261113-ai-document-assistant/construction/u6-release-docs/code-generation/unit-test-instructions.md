# Unit Test Instructions: u6-release-docs

Plan: `code-generation-plan.md` (Steps 1 to 9). Testing Contract: custom. Test-first applies to citation and page-mapping logic, which this Unit does not contain, so each layer is implemented first and then tested. The tests are text checks of the release files; the real behaviour is proved by the live release in Step 9.

## Framework setup

- The tests live in the root build: `src/test/java/dev/docassistant/release/` (`ReleaseScriptShapeTest`, `ReleaseSafetyTest`, `ReleaseConfigTest`, `ReadmeTest`, and the `ProjectFiles` helper). JUnit 5 and AssertJ. No Spring context, no Docker, no network, no Mockito.
- They read project files as text from the repository root. Failure cases use broken fixture strings held in the test classes, so each check is shown to fail on bad input as well as pass on the committed files.
- Surefire runs these as unit tests (`*Test`). They count toward the root build's coverage run but add no production code, so the root floor is unaffected.
- **Prerequisites:** JDK 21 through `JAVA_HOME`. Docker Desktop is needed only for the root `verify` in Step 9 (the existing integration tests), and Docker Desktop plus LM Studio only for the recorded verification command and the live release.

## Commands (run from the project root, Windows PowerShell)

Every `-D` argument is quoted, because PowerShell splits an unquoted `-Dname=value` at the dot.

1. **Runner readiness and this Unit's tests** (Steps 1 to 7):
   ```
   .\mvnw.cmd -q test "-Dtest=Release*Test,ReadmeTest"
   ```
2. **Root build** (Step 9; Docker Desktop required):
   ```
   .\mvnw.cmd verify
   ```
3. **Recorded verification command** (Step 9; Docker Desktop and LM Studio running):
   ```
   powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-unit.ps1
   ```
4. **Failure drill: malformed version** (Step 9; must exit `2` and change nothing):
   ```
   powershell -NoProfile -ExecutionPolicy Bypass -File scripts/release.ps1 -Version 1.2
   ```
5. **Live release** (Step 9; the stack up, LM Studio running):
   ```
   powershell -NoProfile -ExecutionPolicy Bypass -File scripts/release.ps1 -Version 0.1.0 -AllowRebuild
   ```
6. **Failure drill: repeated version** (after command 5; must be refused with exit `2`):
   ```
   powershell -NoProfile -ExecutionPolicy Bypass -File scripts/release.ps1 -Version 0.1.0
   ```

On Linux or macOS, use `./mvnw` and `scripts/release.sh`.

## Expected coverage targets

- **Root floor:** 80% line coverage, unchanged and enforced by command 2. This Unit adds only test code and scripts, so the figure should not fall. The existing 505 tests stay unchanged and green.
- **Focus areas:** every requirement NFR2.9, NFR5.9 to NFR5.11, NFR7.22 to NFR7.26, NFR8.24, NFR9.4, NFR10.3, NFR11.4 and NFR12.24 to NFR12.26 has at least one check, either a test above or a step in the live release.

## Test quality rules

- Every test class covers the happy path and at least two failure cases.
- No test passes regardless of the committed files: each check has a broken fixture that must fail it.
- No test writes outside a JUnit `@TempDir`, and none starts a process or calls a network address.
- Where a text pattern is a heuristic (the status-check rule, the key-on-a-line rule), the patterns are written in the test, named after the requirement, and covered by a broken fixture.
