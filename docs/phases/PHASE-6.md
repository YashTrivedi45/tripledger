# Phase 6 — AI understanding (chat assistant): report

The assistant reads money messages in group chat and **proposes** records; a person confirms, edits or rejects each
one. The model never writes to the ledger: a confirmed card is handed to the same `ExpenseService` /
`ContributionService` that the forms use, with the same confirmation rules, audit and outbox events.

## What was built

### Flow
1. A chat message is created → `chat.message-created` outbox event.
2. `MessageCreatedHandler` (on the single outbox thread) runs only cheap checks: user text, local prefilter
   (digits, ₹/rs, Hinglish money words), assistant enabled for the group, model available. It stores a `PENDING`
   extraction (unique per message + transaction index) and hands it to the assistant's **own worker pool**, so a
   slow model call never delays chat delivery.
3. `ExtractionEngine` (worker): per-member hourly limit, per-group daily call budget (persisted in `ai_usage`),
   claims the extraction with a lease, calls the model, retries timeouts/overload (20s, 40s; 3 attempts), records
   tokens. A sweeper (every 30s) resumes extractions whose worker died or whose retry is due.
4. Each transaction (max 3 per message) goes through the deterministic **planner** (Phase 6 domain): the amount must
   appear in the text, names are matched to members locally (aliases, honorifics, fuzzy), and anything unclear
   becomes a **question card** with buttons. A complete draft is validated with the finance preview (real split) and
   posted as a **proposal card**.
5. Confirm → finance create with `clientRef = ai-<extractionId>` (idempotent; channel `AI_CHAT`). Recorded at once if
   the confirmer is the payer / fund holder / admin, otherwise it waits for the payer exactly like a form entry.

### Claude adapter (`ClaudeExtractor`, anthropic-java 3.22.0)
* Model `claude-opus-5-5` (config `AI_MODEL`), **effort low**, structured output (`ExtractionOutput` JSON schema),
  fixed system prompt with prompt caching, per-message facts (members, sender, fund holder, today) in the user turn,
  the message wrapped as data with injection rules.
* **Server-side refusal fallbacks are enabled** (beta `server-side-fallback-2026-07-01`, `fallbacks: default`): a
  request the primary model declines is retried by the API on a fallback model. Turn off with
  `AI_SERVER_FALLBACKS=false`. A remaining refusal is treated as "no transaction".
* API key only from `ANTHROPIC_API_KEY`; without it the assistant is off and nothing else changes.

### API (`/api/v1/groups/{gid}/extractions`, members only; outsiders get 404)
`GET ?status=open|…`, `GET /{id}`, `POST /{id}/answer {value}`, `POST /{id}/confirm {amount?, description?,
category?, expenseDate?, participantIds?}`, `POST /{id}/reject {reason?}`. Who may act: the sender answers; the
sender, the payer (fund holder for fund money), the contributor or an admin confirm/reject. Audit actions
`AI_QUESTION_ANSWERED`, `AI_PROPOSAL_CONFIRMED`, `AI_PROPOSAL_REJECTED` (finance adds its own audit for the record).

### Other modules (additive)
* chat: `ChatService.postAssistant(...)` (AI_PROPOSAL / AI_CLARIFICATION as a reply to the message),
  `ChatMessage.isUserText()`.
* group: `GroupAccessService.memberContext(groupId, memberId)` for background work.
* finance: `ExpenseService.ASSISTANT_REF_PREFIX`; such expenses are stored with channel `AI_CHAT`.

### Mobile
Assistant cards in chat (`features/assistant/AssistantCard.tsx`): question buttons (and an amount box when allowed),
Confirm / Edit (amount, description) / Reject on proposals, status after confirming. Cards refetch when a new
assistant message arrives; "use the form" answers open the expense form.

### Eval
* `modules/ai/src/test/resources/eval/messages.jsonl`: **225 labelled messages** (English, Hinglish, shorthand
  amounts like 1.5k / 2 lakh / dedh hazaar, fund contributions and fund payments, two-transaction messages,
  chatter, future payments, targets, prompt injection). Regenerate with `eval-tools/generate_eval.py`.
* `ExtractionEvalTest` scores type, amount and payer (after the app's own name matching), writes
  `target/eval-report.json`, and fails below `-Deval.threshold` (default 0.95). It runs only with
  `ANTHROPIC_API_KEY` set; also available as the manual GitHub workflow **Assistant eval** (repository secret
  `ANTHROPIC_API_KEY`).
* `EvalSetShapeTest` (always runs) checks size, coverage and that every labelled amount is in its text.

## Tests executed
* Backend `./mvnw -B spotless:check verify`: all green — ai 20 (1 eval skipped without a key), app 77 including
  `AssistantApiTest` (6): no ledger entry or expense before confirmation; confirm by a non-payer waits for the payer;
  question → answer → proposal → reject; misread amount questioned, then edited on confirm; contribution confirmed by
  the fund holder; chatter ignored and plain messages never sent to the model; 403 for uninvolved members, 404 for
  outsiders; double confirm is idempotent. ArchUnit rules pass.
* Mobile `npm run check`: 93 tests (6 new), typecheck, lint, format; `expo export` OK.
* **Not run: the live eval** — no Anthropic API key is available in this environment, so model accuracy is not yet
  measured.

## Issues found and fixed during the phase
* Background skip check mapped "no reason" to "member gone" (Optional.map with a null result); caught by the API tests.
* Prompt listed categories that finance does not have; aligned with `ExpenseCategory`.

## Known limitations
* Edits on a card cover amount and description (single payer, equal split); other changes go through the form.
* Reimbursement, refund and settlement messages get an explanation card, not a record (settlement is Phase 8).
* Rate limits per member are in memory (per instance); the group daily budget is persisted.

## Remaining tasks
* Run the eval with a real key and agree the accuracy target (proposed: ≥ 95% type, amount and payer).
* Phase 7 onward per the plan.
