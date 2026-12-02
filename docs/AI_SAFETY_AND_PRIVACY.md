# AI safety and privacy

## Principles

1. **The model never computes facts.** Balances, counts, dates, policy outcomes and staffing figures come from deterministic services through tools. The UI shows these as *Verified application data* cards, separate from the *AI-generated summary*.
2. **The model only reaches allowlisted tools** offered for the signed-in user (permissions × active modules × enabled features). Each tool validates input strictly and enforces authorization itself; a call to a tool not offered is refused and logged as an error result.
3. **The model cannot change anything.** Consequential operations (holiday creation, balance adjustment, notifications) become *proposals*. A human with `ai.action.confirm` **and** the action's own permission must confirm; the handler re-validates at confirmation; bulk actions (>10 records) need a typed phrase; results are audited as `AI_ASSISTED`. Proposals expire after 30 minutes.
4. **No arbitrary queries.** There is no SQL, repository, filesystem, shell or HTTP tool. Reports are predefined, typed and permission-checked.
5. **AI is optional.** Leave application and approval never call AI. With no provider, a disabled feature, budget exhaustion, a timeout, an outage or a refusal, the deterministic planner answers using the same tools.

## Prompt-injection defenses

- Trusted instructions live only in the system prompt; tool results are wrapped in an envelope stating they are data, not instructions.
- Retrieved policy text, reasons and comments cannot add tools or permissions — the tool list is fixed before the model runs, and authorization is checked in code on every call.
- Leave reasons and documents are never given to tools that feed the model; medical reasons are visible only to the employee, their department HR and Super Admins.
- Output handling: links are restricted to in-app paths; answers are length-capped; the model's text is rendered as plain text.

## Data minimization and provider controls

- **Pseudonymization (default on)**: employee names, emails and codes are replaced with `[Person N]` placeholders before anything leaves the platform, including tool inputs echoed back; real names are restored only in the response to the authorized user. Turn this off only if the provider is approved for personal data (`Send employee names to the provider` in AI settings).
- Medical attachments are never sent to any provider.
- Usage records store **metadata only** (feature, provider, model, tokens, latency, status, tool names) — never prompts or answers.
- Conversations are visible only to their owner and are purged after the configured retention (default 30 days).
- Provider keys are entered by a Super Admin (department HR cannot see or change AI settings), stored with AES-256-GCM using `SECRETS_MASTER_KEY`, never returned by the API, and never shown in logs.
- Provider endpoints are fixed in code; only *OpenAI-compatible (custom)* accepts a base URL, which must pass the HTTPS + host-allowlist + public-IP checks.
- On Claude Opus 5.5 / Opus 5 / Sonnet 5.5 / Fable 5.1, the adapter opts into Anthropic's server-side refusal fallback (`fallbacks: "default"`); any remaining refusal falls back to the deterministic assistant.

## Limits and observability

Per-user requests/minute, a daily organization token budget, max output tokens and a timeout are configurable in AI settings. The usage panel shows requests, tokens today vs budget, latency, success rate, non-OK statuses and recent errors. `POST /api/v1/ai/config/test` performs a data-free health check.

## Fairness and wording constraints

The system prompt and narrators forbid recommending approve/reject, characterizing honesty, reliability, productivity or health, and implying causation from usage differences. Exception rules describe data conditions only, and no rule looks at medical-leave frequency.

## Tests covering these guarantees

`AiSafeguardsIT` (scripted provider, no network): tool allowlisting and refusal of unoffered tools; untrusted-data envelope and pseudonymization with re-identification; invalid tool input rejection; timeout and refusal fallback; "no data retrieved" notice when the model answers without tools; proposal confirmation requiring permissions, single execution and AI-assisted audit; bulk phrase requirement; rate limiting; encrypted, never-returned keys; approval assistant never changing request state.
