# Security Design: u1-skeleton

Implements `construction/u1-skeleton/nfr-requirements/security-requirements.md` (NFR2.x, NFR3.1, NFR7.x, NFR8.1) using the stack in `tech-stack-decisions.md`, the workflows in `construction/u1-skeleton/functional-design/functional-spec.md` and the boundaries in `inception/contract-design/contract-summary.md` (C3, C5).

## 1. Confidentiality boundary: defence in depth (NFR2.1–NFR2.3)

| Layer | Control |
|---|---|
| Configuration | `ModelGatewayProperties` (typed configuration) has no default base URL. The Spring AI OpenAI auto-configuration's own base-URL default is overridden by binding both chat and embedding base URLs explicitly from these properties |
| Startup validation | `ModelEndpointGuard` runs before any client is built. It fails startup if either URL is blank, cannot be parsed, or has a host outside `allowedModelHosts` (case-insensitive exact host match). The error names the setting or host |
| Client construction | The chat and embedding clients are built only inside the `gateway` package, from validated URLs |
| Architecture test (build-time) | ArchUnit rules fail `mvnw verify` when (a) any class outside `gateway` references Spring AI model or client types, and (b) any class outside `gateway` references an HTTP client type: `RestClient`, `RestTemplate`, `WebClient`, `java.net.http.HttpClient` or `java.net.URL.openConnection`. This closes the "no other outbound client" gap that NFR2 requires |
| Runtime | No other outbound HTTP calls exist. The database is reached only via JDBC |

## 2. Access control in the skeleton (NFR7.1)

- `ApiKeyFilter` is a servlet filter applied to `/api/**`. It compares the `X-API-Key` header with the configured key using `MessageDigest.isEqual` (constant time) and responds 401 with an empty body on a mismatch.
- Startup fails when the key is missing or blank.
- No exemptions are needed yet: health and docs arrive in u4, which also replaces this filter's response with the Problem Details rendering.

## 3. Secrets (NFR7.2)

- The key and every host setting come from environment variables, loaded from `.env` by Compose. `.env` is in `.gitignore`. `.env.example` holds placeholder values only.
- The key is never logged (NFR8.1). Configuration logging prints the names of keys, never their values.

## 4. Input handling (NFR7.3)

- An upload is read into memory (bounded by the multipart limit; u3 raises it to 50 MB) and its SHA-256 is computed from the bytes.
- The file name is stored as a database string only. No file is ever written using it.
- The PDF bytes go straight to the PDF reader. The reader runs on in-memory bytes, never on a path.

## 5. Prompt hygiene (feeds NFR3.1; full tests in u2)

- System instructions are a separate message from the user message.
- Chunks are wrapped as `<source id="S1">…</source>` blocks. The instructions say that text inside sources is reference material, not instructions.
- Citations are built from stored metadata only (BR4.3), so even a manipulated answer cannot invent a source.

## 6. Logging safety (NFR8.1)

Log statements take only IDs, counts, durations and scores as parameters. A log-capture test runs upload and question flows with sentinel strings in the document and the question, and asserts that neither sentinel appears in any log output.

## Compliance controls

Internal confidentiality only (C-02). Sections 1, 3 and 6 above are the controls.
