# Project-Level Rules

> Project-specific specialisation and corrections. Loaded after `org.md` and
> `team.md` as strict-additive guidance.
> Populated by practices-discovery and the self-learning loop.
>
> Use sparingly: most teams don't need a project layer. Reach for it
> only when this specific project needs stable, durable guidance beyond the
> team practice (for example, package-specific release checks or an additional
> regression suite for a legacy component).

## Way of Working

<!-- Project-specific specialisation. Example: -->
<!-- This monorepo requires package-scoped branch names and a package owner -->
<!-- review in addition to the team's normal merge policy. -->
<!-- A project that merges into another branch than team.md names says so on its own line, read before team.md's: -->
<!-- - **Integration branch**: develop -->

## Walking Skeleton

<!-- Project-specific specialisation. Example: -->
<!-- The walking skeleton must exercise the legacy service adapter as well -->
<!-- as the new service boundary. -->

## Testing Posture

<!-- Project-specific specialisation. -->

## Guard Policy

<!-- Project-specific. Mode: strict, relaxed, or off. Strict here holds for every intent, whatever one person asks in chat; relaxed or off here applies to every intent whose policy came from its scope, unless the person sets another; changing this line changes it. A section under the retired Change Control heading, written by an earlier release, is still read. -->

## Deployment

<!-- Project-specific specialisation. -->

## Code Style

<!-- Project-specific specialisation. -->

## Tech Stack

<!-- Technology choices locked for this project. -->

## Decided

<!-- Decisions made in earlier stages that should not be re-asked. -->
<!-- Format: DECIDED: [decision] (Stage [slug], [date]) -->

## Scope Overrides

<!-- Custom scope rules for this project. -->

## Forbidden

<!-- Populated by practices-discovery affirmation gate. -->
<!-- Format: - NEVER [behavior] (affirmed [date]) -->
<!-- Example: - NEVER throw exceptions across service layer boundaries (affirmed 2026-05-17) -->

- NEVER send document text, chunks, embedding inputs or questions to a third-party or cloud AI API, including as a fallback, and never let the OpenAI client default to OpenAI's cloud address. (affirmed 2026-11-14)

- NEVER log document, chunk or question text. (affirmed 2026-11-14)

- NEVER commit the API key or other secrets. (affirmed 2026-11-14)

## Mandated

<!-- Populated by practices-discovery affirmation gate. -->
<!-- Format: - ALWAYS [behavior] (affirmed [date]) -->
<!-- Example: - ALWAYS use Result<T,E> for fallible operations in service layer (affirmed 2026-05-17) -->

- ALWAYS use open-source components only, with LM Studio and open-weight models as the accepted exceptions. (affirmed 2026-11-14)

- ALWAYS require the API key on every endpoint except the health endpoint. (affirmed 2026-11-14)

- ALWAYS keep host-specific settings (LM Studio URLs, database, API key, model names) in external configuration. (affirmed 2026-11-14)

- ALWAYS fail application startup unless both the chat and embedding base URLs are explicitly configured and point at an allowed local LM Studio host (default allow-list: localhost, 127.0.0.1, host.docker.internal; extendable by configuration for a later shared host). (affirmed 2026-11-14)

## Corrections

<!-- Project-specific corrections from human feedback. -->
<!-- Format: NEVER/ALWAYS [behavior] (learned [date]) -->
- ALWAYS exempt the API documentation pages (Swagger UI and the OpenAPI description) from the API key, alongside the health endpoint; every data endpoint, including calls made from Swagger UI, still requires the key. This amends the Mandated API-key rule. (learned 2026-11-14) <!-- cid:261113-ai-document-assistant:requirements-analysis:6d7ba5aaccccdd543b8f2626c2a8dd0ee132dd7a47b6ad72b128de11da215dcb -->
