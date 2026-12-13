# Discovered Rules: AI Document Assistant

Hard constraints the owner confirmed in the practices-discovery interview (Q6 and the Consolidated Summary Confirmation). Sources for each rule are in `evidence.md`.

## Mandated

- ALWAYS use open-source components only, with LM Studio and open-weight models as the accepted exceptions.
- ALWAYS require the API key on every endpoint except the health endpoint.
- ALWAYS keep host-specific settings (LM Studio URLs, database, API key, model names) in external configuration.
- ALWAYS fail application startup unless both the chat and embedding base URLs are explicitly configured and point at an allowed local LM Studio host (default allow-list: localhost, 127.0.0.1, host.docker.internal; extendable by configuration for a later shared host).

## Forbidden

- NEVER send document text, chunks, embedding inputs or questions to a third-party or cloud AI API, including as a fallback, and never let the OpenAI client default to OpenAI's cloud address.
- NEVER log document, chunk or question text.
- NEVER commit the API key or other secrets.
