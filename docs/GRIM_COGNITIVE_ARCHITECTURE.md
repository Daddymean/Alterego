# Grim on-device architecture

Grim is a local cognitive pipeline, not a model-specific personality. A deterministic planner separates primary intent, depth, and explicit follow-up status. A bounded context policy selects recent user/assistant turns. A prompt composer applies identity, epistemic constraints, reflection, and depth. The existing suspend generation function is the inference seam; NanoGrimEngine is the current adapter. The response policy detects exact normalized copies in explicit follow-ups and the orchestrator retries at most once.

Data flow: message + recent history -> GrimTurnPlanner -> GrimContextPolicy -> GrimCognitiveLayer -> inference adapter -> GrimResponsePolicy -> bounded repair or final response.

The classifier is intentionally lexical, not a claim of semantic understanding. Copy checks preserve word order and negation at the cost of missing paraphrases. No extra model call is used for classification. Existing local storage, no-cloud behavior, cancellation, and UI timeout are retained. Context includes recent chat and matching user-approved notes while recall is enabled. The journal is separate.

Acceptance: exact-head Android build, tests and lint; Pixel offline, mixed reflection/depth, follow-up novelty, cancellation, history and response-time validation. CI does not establish actual model quality.

## Work per turn

Opening chat reads local history. Model setup starts on ordinary input or explicit request. Exact /help, /privacy and /count commands render transient results without generation, context assembly or a history write. Readiness is checked on setup and after generation failure instead of before every send.

Arithmetic is code, not inference (GRIM-03). /calc evaluates a bounded expression locally, and /bid computes a whole-dollar bid ceiling from sell price, fees, shipping, desired profit and buyer's premium, echoing every input so a corrected premium visibly retires the old ceiling. Both require their inputs explicitly, guess nothing, and write no history. The synthetic Lot 42 fixture (sell 120, fees 18, ship 12, profit 30: limit 52 at 15% premium, 48 at 25%) is covered by unit tests.

The planner checks continuation only for depth requests with history. Direct prompts omit exploration and reflection instructions. The response path returns immediately for an ordinary statement. Question matching runs only when a question appears, and ordered copy detection runs only for explicit follow-ups. One optional repair reuses the serialized context. These bounds describe code paths, not measured device latency.

## Persistent notes and recursive review

Use /remember auction = include buyer fees to save one topic. /correct auction = include shipping replaces it. /memory lists notes and /forget auction removes that key. The reserved topic always applies to every generated turn with recall enabled. Storage is a local app-private file sealed with Android Keystore AES-GCM, independent of chat clearing. Older preference files are left in place until that sealed copy has been read back and matches them.

**Migration decision.** Notes saved before surrogate-safe truncation can contain a lone UTF-16 surrogate. Migration replaces each unpaired surrogate with U+FFFD and seals that repaired text. The legacy preference files are deleted only after the sealed file reads back as that same repaired text. A failed check leaves both the legacy files and any previous sealed file unchanged. Earlier chats may still contain remembered information. Up to 24 notes, 240 characters each, with at most three exact matching topics per prompt. Only user commands write notes.

/review runs a critique then a revision of the last reply, using the original request still in the 40-turn window. Repeat to review the revision. Only the revision is saved as a chat reply. No autonomous background runs or weight changes.

## Local performance feedback

/stats ranks cumulative elapsed time across the latest 96 measured stages in this process. App CPU time is approximate and excludes external inference services. No text, timestamps, battery or heap measurements are collected. The window resets on process death. Elapsed time includes waits. Failed and cancelled stages count toward cost.

When critique or revision dominates, an explicit KEEP verdict can skip the second review generation. If generation or repair dominates, a complete direct answer of at least 120 characters can survive removal of a recycled trailing question without regeneration. Empty replies and follow-up echoes retain their safeguards. No self-modifying APK or automatic transfer of device metrics. Compare synthetic cases and review Android checks before merging source changes.

## Provider budget and memory controls

The Nano adapter caches the combined token limit for its lifetime. Short prompts use a conservative estimate of three tokens per UTF-16 unit and 96 tokens of headroom. Larger prompts use the provider tokenizer. Output targets are 384 for ordinary turns, 650 for detailed replies, reflection or revision and 192 for critique. These are app settings. When space is tight, one smaller context keeps the latest exchange or two for reflection, saved notes and the full current request. If fewer than 96 tokens remain for output, stop and preserve the draft. Review retains the entire prior answer.

Recall and `/memory` listing read one fresh preferences snapshot each, so the pause flag and selected notes come from the same encrypted document read. An established vault previously read that document twice for enabled recall and listing. Paused recall still reads once and returns no notes. There is no cross-turn plaintext cache, no change to note selection, and no new network or background activity. This is a read-count reduction, not a measured latency or battery claim.

The chat shows the topic names supplied for a reply. This records inclusion, not whether a note influenced the result. Topic names remain with saved chat after forgetting a note. Use /memory off to pause retrieval, including always, and /memory on to resume. Earlier chat remains in context. Clear chat separately to remove it. A short first-person preference can produce an editable suggestion. It is only written when the user submits a memory command. Use /correct to replace an existing topic.

For a repeatable device comparison, run /stats reset, ask the same short question, follow up with “Go deeper”, then run /review and /stats. Compare BUDGET, GENERATE, CRITIQUE and REVISE under the same model version, history and power conditions. Include a long Unicode input and a cancellation check. No measurements leave the device automatically.
