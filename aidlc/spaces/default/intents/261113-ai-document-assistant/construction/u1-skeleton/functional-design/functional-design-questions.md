# Functional Design Questions: u1-skeleton

Inputs: `inception/units-generation/unit-of-work.md` (U1), `unit-of-work-story-map.md` (US1.1, US2.1, US2.2, US4.2, US4.3, US5.6), `inception/user-stories/stories.md`, `inception/requirements-analysis/requirements.md`, `inception/domain-design/components.md`, `inception/contract-design/contract-summary.md`.

Almost everything for this Unit is already settled upstream. These two defaults shape the test-first page-mapping and citation logic, so they are worth confirming before the tests are written.

## Q1. [Architect] How should a page's text be split into chunks?

Why it matters: chunk size drives both retrieval quality and the prompt size that the 15-second answer budget has to fit. Chunks never cross a page boundary (FR2.3).

A. About 1,000 characters per chunk with about 150 characters of overlap, split on paragraph or sentence boundaries where possible. A short page becomes a single chunk. Both values are configurable (recommended)
B. One chunk per whole page, never split
C. About 500 characters per chunk with about 100 characters of overlap
D. Not yet decided
X. Other (please specify)

[Answer]: A. ~1,000 characters with 150 overlap, split on paragraph/sentence boundaries, never across a page boundary, short pages stay one chunk. Both values configurable. As recommended — the never-across-a-page rule is what guarantees each chunk maps to exactly one page for citations. One test-first case worth adding now, while you're writing the page-mapping tests: a chunk that the overlap makes span the visual boundary between page 3 and page 4. Your rule says never cross a page, so assert that this produces two chunks, one cited as page 3 and one as page 4, never a single chunk that claims both. That edge case is exactly where page-mapping bugs hide.
**Mode:** chat

## Q2. [Architect] How does the model mark which chunks it used?

Why it matters: citations are built only from chunks the answer references (FR4.8). The skeleton needs a reference format the test-first citation tests can pin down.

A. Chunks are labelled `[S1]`…`[Sn]` in the prompt, and the model cites inline as `[S2]`. The service parses the labels, maps each to its chunk's document and page, and builds the citation list from those. In the skeleton, labels that match no chunk are simply ignored; U2 adds the full validation and not-found rules (recommended)
B. The model returns structured JSON listing the labels it used
C. No references: cite every retrieved chunk
D. Not yet decided
X. Other (please specify)

[Answer]: A. Chunks labelled [S1]…[Sn] in the prompt, model cites inline as [S2], service maps labels back to document+page. Unknown labels ignored in the skeleton; U2 adds full validation and not-found rules. As recommended — inline labels are more robust on a 7B model than requiring structured JSON output.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Chunking: about 1,000 characters with about 150 characters of overlap, split on paragraph or sentence boundaries. A chunk never crosses a page boundary, and a short page stays one chunk. Both values are configurable.
- Test-first page-boundary case: where overlap would carry text from the end of page 3 into page 4, the result is two chunks, one cited as page 3 and one as page 4, never a single chunk claiming both. Overlap is taken only from within the same page.
- Source marking: chunks are labelled `[S1]`…`[Sn]` in the prompt, and the model cites inline as `[S2]`. The service maps labels back to document and page and builds citations only from referenced chunks.
- In the skeleton, unknown labels are ignored. U2 adds full validation and the not-found rules.

- Looks correct
- Request changes

[Answer]: Looks correct
