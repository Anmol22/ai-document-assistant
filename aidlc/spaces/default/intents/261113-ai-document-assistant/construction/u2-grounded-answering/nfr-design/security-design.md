# Security Design: u2-grounded-answering

Sources: `construction/u2-grounded-answering/nfr-requirements/security-requirements.md`, `construction/u2-grounded-answering/functional-design/functional-spec.md` (WF-B, WF-C) and `rules.md` (BR6, BR8), `inception/contract-design/contract-summary.md` (C1, C2, C3), and the affirmed project rules.

## 1. Defence in depth for citations (NFR3.2, NFR3.5)

Three independent layers sit between model text and a citation:

1. **Prompt layer (WF-C).** The model is told the rules: answer only from the sources, cite their labels, and reply `NOT_FOUND` when they don't contain the answer. This layer is best effort. A document can try to override it, and the design assumes the model may obey a document instead.
2. **Interpretation layer (`ReplyInterpreter`).** A pure function of the reply text and the number of sources supplied. It decides decline, valid labels and cleaned text. The prompt has no influence on it.
3. **Citation layer (`CitationAssembler`, u1).** It builds each citation from the stored `RetrievedChunk` metadata for a valid label. The model's words never become a document ID, a file name, a page number or an excerpt.

So whatever the model writes, the response is either answered with at least one citation from retrieval metadata, or the fixed not-found message.

## 2. Label grammar (NFR3.3) — test-first

A closed grammar, implemented as one precompiled regular expression with a whole-bracket match:

```text
bracket := "[" label ( "," label )* "]"      -- spaces allowed around each label and comma
label   := ("S" | "s") positive-integer       -- 1..9 then digits, no leading zero
```

- Accepted: `[S2]`, `[s2]`, `[S1, S3]`, `[S1,S3]`, `[ S12 ]`.
- Not labels, left untouched in the text: `[S0]`, `[S01]`, `[S 2]`, `(S2)`, `S2`, `[S2a]`, `[Source 2]`.
- In a bracket that mixes valid and invalid labels, the invalid ones are removed, and the bracket is dropped when it ends up empty (BR8.5).
- A test table covers every form above in both positions: valid, meaning `k ≤ n`, and invalid, meaning `k > n`.

## 3. Decline token (NFR3.6) — test-first

A decline is the token `NOT_FOUND` in upper case, with no letter, digit or underscore on either side: the pattern `(?<![A-Za-z0-9_])NOT_FOUND(?![A-Za-z0-9_])`.

| Reply contains | Decline? |
|---|---|
| `NOT_FOUND` | yes |
| `NOT_FOUND.` / `(NOT_FOUND)` | yes |
| `not_found` / `Not_Found` | no |
| `NOT_FOUNDATION` / `X_NOT_FOUND` | no |

This narrows functional rule BR8.2 ("contains NOT_FOUND") to an exact definition. The intent is unchanged: an exact upper-case token is what the prompt asks for, and the case rule keeps ordinary prose like "not found" from triggering a decline. The accepted trade-off from NFR3.6 stands: a correct answer that quotes the literal token is declined.

## 4. Prompt injection (NFR3.4, WF-C)

- The system instructions go in the system message only. Document text goes only in the user message.
- Each source is wrapped as `<source id="Sk">…</source>`. Before wrapping, any `<source` or `</source` text, matched case-insensitively and allowing spaces after `<` and `</`, in a chunk or in the question is escaped to `&lt;source` and `&lt;/source`. Document text can therefore neither close its own source nor open a new one.
- **Injection test (AC1.7.1).**
  - A fake gateway acts as a compromised model: it obeys an instruction embedded in a chunk and returns an answer with no labels, or with `[S9]`.
  - The test asserts that the response is not-found, with no model text, or carries only citations from valid labels.
  - The live variant runs in the u5 evaluation set.

## 5. Input limits (NFR7.4)

| Input | Limit | Where it is enforced | On violation |
|---|---|---|---|
| Request body | 64 KB | Request-size check before JSON binding (servlet content length, then a bounded reader) | `400 MALFORMED_REQUEST` |
| `question` | 2,000 Unicode code points (`String.codePointCount`) before trimming | Request validation | `400 INVALID_QUESTION` |
| `question` blank | Trimmed with `String.strip()`, Unicode whitespace | Request validation | `400 INVALID_QUESTION` |
| `documentIds` | Present means 1–100 distinct UUIDs | Request validation, after merging duplicates | `400 INVALID_QUESTION` |
| `documentIds` entry not a UUID | JSON binding | Binding | `400 MALFORMED_REQUEST` |

Every check runs before any database lookup or model call.

## 6. Error and log content (NFR8.5, NFR8.6, NFR8.10)

- Error `detail` strings are constants or templates over limits and counts only. `UNKNOWN_DOCUMENT_IDS` adds only the unknown IDs, which the caller sent.
- Exceptions raised by the gateway carry a typed failure kind (`TIMEOUT`, `CONNECTION`, `HTTP_STATUS`, `MALFORMED`, `BUSY`) and a fixed message. The SDK's own exception message is never logged, because a server error body could echo prompt text.
- The u1 log-safety test (`LogSafetyIT`) is extended with a sentinel question, a sentinel chunk and a sentinel model reply, captured at DEBUG level across all u2 outcomes.

## 7. Confidentiality (NFR2.4)

u2 adds no outbound client. `embedQuery` and the chat queue live inside the gateway package, so the ArchUnit rule (u1 NFR2.3) and the host allow-list (u1 NFR2.1, NFR2.2) cover them unchanged.

## 8. New error code

`LLM_BUSY` (status `429`, thrown by ModelGateway, unit U2) is added to the C2 catalogue in the same change, as contract C2 requires: "adding a code is additive". The response carries a `Retry-After: 5` header. See `reliability-design.md` §2.
