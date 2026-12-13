# Feasibility Questions

Upstream: `aidlc/spaces/default/intents/261113-ai-document-assistant/ideation/intent-capture/intent-statement.md`

## Q1. [Platform engineer] What hardware does the shared host offer for running the local model?

Why it matters: a local LLM's answer time depends almost entirely on the host. This also turns the "a few seconds per answer" goal into a measurable target (review finding R-01 on the intent).

A. A GPU with at least 8 GB of video memory
B. CPU only, with 16 GB of RAM or more
C. Apple Silicon (M-series) with unified memory
D. Not yet known
X. Other (please specify)

[Answer]: A. GPU with 8+ GB VRAM. The reference machine is my laptop (Windows, RTX 3080 laptop GPU). Latency target: 95% of answers within 15 seconds end to end on that laptop (no streaming in v1). I'll tighten it once we have real measurements.
**Mode:** chat

## Q2. [Platform engineer] Where does LM Studio run relative to the service?

Why it matters: LM Studio is a desktop or headless app, not a typical container image. This decides how the Docker setup reaches it.

A. On the same host, outside Docker, with the container calling the host's LM Studio port
B. On a different machine on the same internal network
C. It must run inside Docker alongside the service
D. Not yet known
X. Other (please specify)

[Answer]: A. Same host, outside Docker.
**Mode:** chat

## Q3. [Security / compliance] Must embeddings also be produced locally, and does any formal regulation apply to the documents?

Why it matters: embedding text with a cloud API would send document content off your infrastructure, just as a cloud LLM would.

A. Embeddings must be local too (for example an embedding model in LM Studio); no formal regulation, just internal confidentiality
B. Embeddings must be local, and a formal regime applies (please name it, e.g. GDPR, HIPAA, SOC 2)
C. A cloud embedding API is acceptable
D. Not yet known
X. Other (please specify)

[Answer]: A. Embeddings: yes, produced locally by an embedding model in LM Studio, so no document text leaves the machine. Regulation: no formal regulation applies; internal confidentiality only.
**Mode:** chat

## Q4. [Architect] Must uploaded documents and their index survive a restart of the service?

Why it matters: this decides between an in-memory vector store, a file-backed one, or a database such as PostgreSQL with pgvector, which adds a container to the Docker setup.

A. Yes, they must persist across restarts and redeploys
B. No, re-uploading after a restart is acceptable
C. Not yet known
D. Not applicable
X. Other (please specify)

[Answer]: A. Yes, documents and their index must survive restarts and redeploys. PostgreSQL with pgvector is fine.
**Mode:** chat

## Q5. [Architect] What library size should the first version handle?

Why it matters: size drives the vector store choice and how long ingestion may take.

A. Small: up to about 100 PDFs, each up to about 200 pages
B. Medium: hundreds to a few thousand PDFs
C. Large: tens of thousands of PDFs or more
D. Not yet known
X. Other (please specify)

[Answer]: X. Design for up to about 50 PDFs, from a few pages up to about 800 pages each.
**Mode:** chat

## Q6. [Delivery lead] Are there timeline, budget or organizational constraints?

A. None: no deadline, no budget beyond the existing host, no blockers
B. A deadline (please give the date)
C. Licensing limits, such as free or open-source components only
D. Not yet known
X. Other (please specify)

[Answer]: C. No fixed deadline and zero budget. Open-source components only, with LM Studio and open-weight models as the accepted exceptions.
**Mode:** chat

## Q7. [Platform engineer] Is your laptop also the shared host the team uses in v1, or only the reference machine for measuring?

Why it matters: the intent says the service runs in Docker on a shared host for one internal team, while the latency target is set on your Windows laptop. If they differ, the shared host's hardware and network reachability are open questions.

A. The laptop is the shared host for v1; teammates reach it over the internal network
B. The laptop is only the reference for development and measurement; the shared host is a separate machine with comparable or better hardware
C. The laptop is the only deployment for now; the shared team host comes later
D. Not yet defined
X. Other (please specify)

[Answer]: C. The laptop is the only deployment for v1. Keep the service in Docker as designed, so it can move to a shared host for the team later without code changes. That later host should have similar or better hardware.
**Mode:** chat

## Consolidated Summary Confirmation

Does this all look correct before I generate the artifact?

- Hardware: your Windows laptop with an RTX 3080 laptop GPU (8+ GB VRAM) is the reference machine.
- Latency: 95% of answers within 15 seconds end to end on that laptop, with no streaming in v1. You'll tighten it after real measurements.
- Deployment: the laptop is the only deployment for v1. The service runs in Docker so it can later move to a shared team host of similar or better hardware without code changes.
- LM Studio: same host, outside Docker. It serves both the chat model and the embedding model, so no document text leaves the machine.
- Regulation: none formal, internal confidentiality only.
- Persistence: documents and their index survive restarts and redeploys, using PostgreSQL with pgvector.
- Library size: up to about 50 PDFs, from a few pages to about 800 pages each.
- Constraints: no deadline, zero budget, open-source components only, with LM Studio and open-weight models as the accepted exceptions.

- Looks correct
- Request changes

[Answer]: Looks correct
