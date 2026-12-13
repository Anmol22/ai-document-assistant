# Code Generation Plan Approval

AI-DLC writes this file when it asks you to approve the plan. To answer here
instead of in chat, write your answer after `[Answer]:` and tell me in chat when you are done.

## Plan Approval

Approve the code plan for u5-evaluation?

- Builds: the on-demand evaluation command.
- **A separate Maven project** in `evaluation/` that the root build never sees.
- **Samples and cases:** four small authored sample PDFs, a 20 + 5 question case file and one warm-up question, with an offline check that every expected page really holds its answer.
- **The runner:** uploads the samples (or reuses them), asks every question one at a time limited to those samples, scores each citation, works out p95 latency, and prints a pass or fail against NFR1...
- **Run scripts:** `scripts/evaluate.ps1` and `scripts/evaluate.sh`.

Full plan: aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u5-evaluation/code-generation/code-generation-plan.md
Test instructions: aidlc/spaces/default/intents/261113-ai-document-assistant/construction/u5-evaluation/code-generation/unit-test-instructions.md

[Approval Fingerprint]: sha256:v3:9f9d66ba1cc9c11bc68c9084c75c868f0e4b3678955d90052fbef5708ad05f16
[Planned Source]: c4e49ca1408391889f4a3149a7a087253742bad1f8ee95b221cace8be17af217

- A. Approve Plan
- B. Request Changes
- C. I'll edit the files

[Answer]: A. Approve Plan
