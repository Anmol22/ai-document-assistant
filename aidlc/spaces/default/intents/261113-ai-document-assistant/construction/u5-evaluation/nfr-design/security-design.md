# Security Design: u5-evaluation

Inputs: `nfr-requirements/security-requirements.md` and `tech-stack-decisions.md` (NFR2.7, NFR2.8, NFR7.18 to NFR7.21, NFR8.22, NFR8.23, NFR12.19 to NFR12.23), `functional-design/functional-spec.md` and `rules.md` (BR20 to BR25), `inception/contract-design/contract-summary.md` (C1, C2), and ADR-005.

This Unit is a client with no port, no storage and no users. The design below makes each security rule hold by construction, so a test proves a property of the code's shape and not only of one run. Section 7 also settles the four points the NFR Requirements review left for this stage.

## 1. Holding the key (NFR7.18, NFR7.19, NFR7.20)

- The key lives in one small value type, `ApiKey`. Its text form is a fixed mask, so a stray string concatenation, a log call or an exception message that includes the object prints the mask and never the key. Its real value is read in exactly one place, the client that sets the `X-API-Key` header.
- Configuration problems name the setting (`API_KEY is not set`), never its value.
- The run scripts hand the key to the program through the process environment, never as a command-line argument, because command lines are visible to other programs on the machine. The script reads it from the environment or from the uncommitted `.env`, as the smoke scripts do, and prints nothing about it.
- The module's committed files contain no key, no default key and no example value other than the placeholder text already in `.env.example`.

## 2. One destination, no redirects (NFR2.7, NFR7.18, NFR11.2)

- All traffic goes through one client class that is built once from `BASE_URL`. The address must be a valid `http` or `https` address with a host; anything else is `could not run`.
- The client never follows a redirect. A `3xx` answer is treated as a failed call, so a redirecting service cannot move the key to another host.
- No other class opens a connection. A build test lists the module's imports and dependencies and fails if any other HTTP, AI or cloud client appears, or if any class outside the client package uses `java.net` connection types.

## 3. Library protection by construction (NFR7.21)

The rule "delete only what the run uploaded, ask only about the samples" is built into the types, so a later edit cannot break it without changing a signature.

| Property | How it is built in |
|---|---|
| Only the five C1 operations exist | The client exposes five methods: list documents, upload, get document, delete document, ask question. It has no general "send this request" method |
| Delete takes only uploaded documents | `LibrarySession` hands out an `UploadedDocument` type for entries with origin `uploaded`; the delete method accepts only that type. A reused entry has a different type that cannot be passed to delete |
| Questions are scoped to the run | The scope is built from the session's entries once; the ask method has no parameter for a document list and no way to ask unscoped |
| The one wider read | The document list is called once, by the preflight, and the result is discarded after the status check |
| Cleanup always tries | One `finally`-style step runs after the run whatever happened, including an unexpected error (section 5) |

## 4. Output that cannot carry content (NFR2.7, NFR8.22, NFR8.23)

- The report printer builds each line only from case ids, enumerations, numbers, sample file names, request IDs and error codes. No field that holds free text (a question, an answer, an excerpt, a problem `detail` or `title`) is ever passed to it, and the response reader does not keep those fields. The scorer reads `answered` and, per citation, `documentId` and `page`, and drops everything else when the body is parsed.
- Request IDs the runner sends use the form `eval-<tag>-<part>`, where `<tag>` is eight random hexadecimal characters chosen once per run and `<part>` names the call: the case id for a question (`E07`, `U03`), `warmup` for the warm-up, `list` for the preflight, `up<n>` for the n-th upload, `st<n>` for the polls of the n-th sample, and `del<n>` for its delete. Every form is at most 24 characters from `A-Za-z0-9-`, so it always satisfies the service's `[A-Za-z0-9._-]{1,64}` rule (u4 BR17.1). The report prints the ID on every `ERROR` line and on a stop.
- Unexpected failures print the exception's class name and the step name and nothing else, so no message or stack trace (which can carry request text or the address with a key in it) reaches the terminal (NFR12.22).

## 5. Failure paths keep their promises (NFR12.19 to NFR12.23)

- Every call has a time limit set where the client is built: 5 seconds to connect, 30 seconds for list, upload, status and delete, and `QUESTION_TIMEOUT` for a question. A response body is read through a bounded reader that stops at 1 MiB.
- The top-level step of the program catches anything unexpected, runs the same cleanup as a normal end, prints the one safe line, and exits with `2`.
- A lost upload response stops the run; the next run finds the sample as a duplicate and reuses it (NFR12.23). Because a reused sample is never deleted, such a leftover is small and visible in the library and can be deleted by hand; this is the cost of never guessing an id.

## 6. Content and supply (NFR2.8, NFR7.20)

- Each sample's authored text sits in a committed text file next to the generated PDF, so a reviewer can read what is in the repository. A test regenerates the PDFs and compares bytes (NFR12.21), which also shows if a library upgrade would change the committed files.
- Libraries are open source only: PDFBox, Jackson, JUnit 5, AssertJ, JaCoCo, Spotless, Maven Shade (see `tech-stack-decisions.md`).
- A test scans the module's committed files for what a real key assignment would look like (a non-placeholder value after `API_KEY=`).

## 7. Points settled here from the NFR Requirements review

| Point | Settled as |
|---|---|
| `.dockerignore` does not yet list `evaluation/` | Code Generation adds the entry. Until then the image excludes the module only because the `Dockerfile` copies named paths. The claim in `tech-stack-decisions.md` that the file "also lists" it describes the end state |
| PDFBox version is not managed by the Spring Boot bill of materials | Code Generation reads the version the service resolves (`mvnw dependency:tree` at the root), pins that version in the module's `pom.xml`, and records it in the module's ADR. NFR12.21's regeneration test catches a version change that alters the sample bytes |
| Request ID for calls without a case id | The forms in section 4 |
| NFR1.16 has no numeric bound | The timed window holds only `send` and the bounded body read. The check allows at most 0.25 seconds of measured time beyond a fixed fake delay, and a scorer made to sleep for 1 second must not change the measured time at all |

## Not applicable

| Topic | Reason |
|---|---|
| Authentication flows, sessions, CSRF, security headers | The Unit serves nothing |
| Encryption at rest or in transit design | The runner stores nothing. Transport is whatever scheme `BASE_URL` names; the default deployment is the local machine over plain `http`, as for the smoke scripts |
| Audit logging | The terminal report is the record; the service's own log holds the request IDs |
