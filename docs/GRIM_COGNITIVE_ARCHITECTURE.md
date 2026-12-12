# Grim cognitive architecture: first increment

Grim is a local cognitive pipeline, not a model-specific personality. A deterministic planner separates primary intent, depth, and explicit follow-up status. A bounded context policy selects recent user/assistant turns. A prompt composer applies identity, epistemic constraints, reflection, and depth. The existing suspend generation function is the inference seam; NanoGrimEngine is the current adapter. The response policy detects exact normalized copies in explicit follow-ups and the orchestrator retries at most once.

Data flow: message + recent history -> GrimTurnPlanner -> GrimContextPolicy -> GrimCognitiveLayer -> inference adapter -> GrimResponsePolicy -> bounded repair or final response.

The classifier is intentionally lexical, not a claim of semantic understanding. Copy checks preserve word order and negation at the cost of missing paraphrases. No extra model call is used for classification. Existing local storage, no-cloud behavior, cancellation, and UI timeout are retained. Context is recent chat only, not journal or persistent user profiling. No new provider, memory store, or network access is introduced.

Next increment: typed provider capabilities and model-aware token budgeting; then evidence-linked optional memory retrieval with explicit privacy controls. Measure real-device latency and response quality before introducing model-assisted classification or semantic verification.

Acceptance: exact-head Android build, tests and lint; Pixel offline, mixed reflection/depth, follow-up novelty, cancellation, history and response-time validation. CI does not establish actual model quality.

## Work per turn

Opening chat reads local history. Model setup starts on ordinary input or explicit request. Exact /help, /privacy and /count commands render transient results without generation, context assembly or a history write. Readiness is checked on setup and after generation failure instead of before every send.

The planner checks continuation only for depth requests with history. Direct prompts omit exploration and reflection instructions. The response path returns immediately for an ordinary statement. Question matching runs only when a question appears, and ordered copy detection runs only for explicit follow-ups. One optional repair reuses the serialized context. These bounds describe code paths, not measured device latency.
