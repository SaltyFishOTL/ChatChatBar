---
name: chatbar-long-term-memory
description: Maintain and diagnose ChatBar long-term memory v2 across source-turn identity, interrupted-reply persistence, derived T labels, HEAD, Episode/Arc/Era Archive, durable gaps and backfill, manual full/HEAD regeneration, historical source-mutation repair, compression budgets and decisions, tier revisions, prompt injection, SaveSlot migration, coordinator-owned runtime work, and memory UI. Use when changing long-term memory behavior or when chat/context/RAG grouping, interrupted assistant replies, or historical message edits/deletes may affect source-turn evidence.
---

# ChatBar Long-Term Memory

Preserve timeline coverage and user data across every layer. Treat memory changes as persisted state-machine changes, not isolated UI or prompt edits.

## Required Reads

1. Read doc/long_term_memory_v2_handoff.md for current work, evidence, and next test. Verify volatile claims in code.
2. Read references/invariants.md before any change.
3. Read references/state-machines.md when touching Episode generation, backfill, source repair, compression, revisions, concurrency, or recovery.
4. Read target implementation and tests before editing.

## Entry Points

- The optional 剧情大纲 page follows 当前状态 in `ChatSettingsDialog`. The outline is a session-owned forward draft; `StoryOutlineCoordinator` handles its own cadence and cancellation. The injection preview displays it beneath Archive + HEAD, gated by both outline switches. It is independent of memory source repair, history, compression and the Archive budget.

- Persisted models: data/local/entity/LongTermMemory.kt, ChatMessage.kt, ChatSession.kt, AppSettings.kt, SaveSlot.kt.
- Storage: data/repository/MemoryRepository.kt, ChatRepository.kt. `JsonFileStorage.saveAll` is per-file, not a batch transaction; partial success updates only completed cache entries. `commitStateLast` persists a journal before nodes/revisions and advances the state pointer last; `getState` replays interrupted journals. `MemoryRepositoryDeletionJournalTest` covers partial-node-batch restart, replay idempotence, and cleanup before/after state publication.
- Whole-app .cbbackup preserves all memory nodes, revisions, journals and durable checkpoints. Incremental copy/rebinding uses domain/backup/BackupMergeMemory.kt to remap global node/history identities and recompute parent proofs, preserving source-turn/version identities and leaf fingerprints without AI calls. SessionScopedJobRegistry task lifetime, memory state/archive/HEAD locks and commitStateLast/journal replay hold LocalDataMaintenance across the whole transaction. Use chatbar-app-backup; current-only SaveSlot semantics remain independent.
- SaveSlot snapshot transport: domain/chat/SaveSlotPackageStorage.kt. v8 keeps only the current memory snapshot in the manifest; histories, running tasks, and coordinator state remain excluded.
- Core behavior: domain/memory/LongTermMemoryService.kt, MemoryHeadUpdatePolicy.kt, MemoryBackfillPolicy.kt, MemoryCompressionDecisionPolicy.kt, MemoryRegenerationPolicy.kt, MemoryModelPreflightPolicy.kt, MemoryAiGateway.kt, MemoryAiFailurePolicy.kt, and focused policies under domain/memory/.
- App-owned maintenance: domain/memory/LongTermMemoryAutoMaintenanceCoordinator.kt. Episode grouping owner: MemoryEpisodeBatchPolicy.kt. Semantic source evidence owner: MemorySourceFingerprint.kt.
- Historical source repair: domain/memory/MemorySourceRepairPolicy.kt and MemorySourceRepairProgress.kt.
- Timeline/context boundaries: domain/chat/TimelineTurnPolicy.kt, TimelineArchiveBoundaryPolicy.kt, ContextWindowManager.kt, ChatHistoryPromptPolicy.kt, InterruptedReplyPolicy.kt.
- Injection: domain/chat/ChatRequestMemoryPolicy.kt, PromptAssembler.kt; actual-request diagnostics: utils/DebugLogManager.kt, ui/chat/DebugLogDialog.kt; AI task templates: domain/prompt/PromptTemplates.kt.
- RAG boundary consumers: domain/rag/ChatMemoryIndexPolicy.kt, RagManager.kt, RagRepository.kt. Automatic chat-memory indexes and model-facing source summaries omit recognized assistant action menus while keeping the exact user input and a single provable choice from the preceding turn. Derived chunks keep a separate dependency on the choice's source reply for edit/delete invalidation. Previous RAG content versions are excluded until rebuilt. Long-term memory source evidence for affected turns cannot migrate through raw legacy hashes. Preserve a withheld hashless or rolled legacy HEAD and the withheld marker on unverifiable legacy references across edits, restore, and reload. Rolling HEAD updates inherit provenance; initialization and rebuild establish verified input. An old SaveSlot with the same original session owner can inherit local withholding for identical legacy reference bodies and source ranges when node IDs or stable legacy origins match, or when a HEAD's version, source boundary and body match. Capture stored withholding evidence before read-time pruning can delete inactive nodes. For proven same-session snapshots, use stable legacy origins across v3 conversions and newer archives of already converted nodes. Packaged storage reads the original owner from its manifest. Before a recognized source-menu mutation, record that evidence while the old transcript is available, including while memory is disabled.
- UI orchestration: ui/chat/ChatViewModel.kt, ChatSettingsDialog.kt, ChatScreen.kt.
- Verification: matching JVM tests under app/app/src/test/ and Compose tests under app/app/src/androidTest/.

All source paths above are relative to app/app/src/main/java/com/example/chatbar/ unless stated otherwise.

Use chatbar-prompt-pipeline when changing general prompt layering or final message order. Long-term-memory delivery still requires this skill because Archive/HEAD have stricter evidence and injection rules.

## Workflow

1. Classify change: identity, context boundary, Archive/HEAD, gap/backfill, manual regeneration, source mutation repair, compression/decision continuation, history, injection, migration, or UI.
2. Write affected invariants and state transitions before editing.
3. Trace source-of-truth fields from persisted entity through service, ViewModel, and UI. Do not encode policy independently in multiple layers.
4. Check adjacent consumers whenever source-turn grouping changes: direct context, pending Episode input, display T, and RAG chunks.
5. Preserve old JSON with defaults and make repair/migration idempotent. Never infer lost summaries or split unverifiable coverage.
6. Add a pure policy test for each boundary and an integration/UI test for each user-visible transition.
7. Update handoff by replacing stale facts after verification or before asking for manual testing.

## Critical Review Checks

- MemoryAiGateway inherits the selected model parameters at every stage and retry, including compression planning; it adds no task-owned token/thinking limit and keeps explicit model limits.
- MemoryAiGateway declares separate MEMORY_EPISODE, MEMORY_COMPRESSION_PLAN, MEMORY_COMPRESSION and MEMORY_HEAD contexts; correction attempts use REPAIR. AiTaskRun groups retry attempts and compression planning/summary. Refusal/filter and cancellation bypass retryMemoryAiOutput immediately; existing transport/output budgets apply only to other failures.

- Distinguish durable facts from current eligibility. Context changes may hide work; they must not erase missing-memory facts.
- Distinguish live in-process work from persisted crash residue. Internal reads must not cancel their own active task.
- Keep failed work visible and retryable. Preserve source data, pending ranges, gaps, source-repair roots, and completed batches.
- After the current session model resolves and passes the same authentication check used for work, clear only persisted `PREFLIGHT` failures whose message exactly equals `MEMORY_MODEL_CONFIGURATION_ERROR`, including matching session Archive/HEAD mirrors and backfill state. Preserve request/network/output failures and every unrelated preflight error.
- Keep RAG storage independent from long-term memory while using consistent source-turn boundaries.
- Persist manually interrupted assistant drafts with nonblank body or reasoning through `ChatRepository`, preserving the current user source turn. Reasoning-only regeneration selects a new empty-body version so old text cannot reenter chat history. Refresh the durable timeline before clearing same-ID streaming state and releasing the responding gate, then enqueue maintenance. Fully empty placeholders remain excluded; interrupted drafts skip full-completion-only side effects.
- Reject preview or injection changes that leak raw source turns through the long-term-memory block.
- Generate multi-turn Episode as one direct aggregate body. Keep coverage program-owned through ordered source IDs and hashes; never ask AI for per-turn proof text.
- Treat `episodeMaxSourceTurns` as exact target count. A trailing remainder is normal pending, never a Gap. Only a historical internal one-turn remainder bounded by active memory on both sides may be committed alone.
- Compare source meaning with `sourceFingerprints`; numeric `orderKey` and `updatedAt` are excluded. Preserve legacy hashes only for safe one-time migration and structural compatibility.
- After explicit historical message-order repair or undo, run source-mutation detection only; never start AI repair automatically. Order repair may change `orderKey` but must preserve source identity, message content, images, and timestamps.
- Automatic Archive→HEAD, manual gap-backfill, and explicit source-repair model calls belong to the application coordinator; page ViewModels only observe coordinator progress. Use per-session demand versions so work arriving during a pass or runner shutdown cannot be lost. Page destruction must not cancel work. Only current session receives new automatic work.
- Opening chat selects coordinator ownership but does not enqueue `SESSION_LOADED`; opening the long-term-memory page may enqueue it after state loads. Persisted user/reply/delete events still enqueue automatic work. Keep direct-context loading bounded to recent complete turns plus every pending source-turn ID required by memory safety.
- Explicit session deletion is different from page/session switching: reject new coordinator work, cancel and join every application-owned memory job for that session, then remove persisted session and memory data.
- Treat compression choices as immediate persisted state transitions. Hide the pending choice before coordinator continuation; page ViewModels must not own the follow-up model task.
- Full regeneration resets derived memory only, seeds eligible raw sources through `MemoryRegenerationPolicy`, then reuses coordinator-owned backfill, compression decisions, progress, pause/retry, and final HEAD rebuild. Do not create a second Archive generation loop.
- Keep HEAD modes distinct: initialize from opening plus first round, update by exactly one baseline group, and backfill from compiled Archive plus latest eligible baseline group.
- Keep HEAD injection validity separate from maintenance freshness. A source-valid lagging HEAD stays injectable with its real through-T; chat never awaits HEAD generation. Historical blank, multi-step lag, Gap-crossing, and stale HEAD recovery are automatic background `BACKFILL`, not manual Gap backfill.
- Detect historical source edits and partial-turn deletions without calling AI. Stop stale roots and stale HEAD from injection before repair.
- Start source repair only from explicit user action. Rebuild immutable dependencies; never accept old summary text by updating only its hash.
- Treat whole-turn deletion separately: remove tombstones from the display timeline, compact derived T, project affected Episode/Arc/Era relationships without changing body text, cascade only empty parents, clear an affected HEAD, and reset current-session checkpoints through a crash-safe journal. Never create a Gap, backfill warning, or AI source-repair task for that deleted identity.
- Reject compression that skips, overlaps, reorders, duplicates, or invents coverage.
- Before every Arc/Era compression, run one non-JSON selection planner over the same children. Keep its short editorial plan runtime-only, then feed it and the original children to the formal compressor. Never persist the plan or treat it as evidence.
- Apply the exact stage, retry accounting, output-limit omission, and terminal-error rules in `references/invariants.md` and `references/state-machines.md` to planner, Episode, compressor, and HEAD calls. Do not collapse transport failures and invalid output into one counter.
- Compressor returns only consumed continuous-prefix IDs and one plain, selective 60–300-character target summary; program accepts 50–400 and builds ancestry proof from child hashes. Never require per-child prose, equal detail allocation, ornate scene writing, or mechanical child concatenation. Lower-tier input may include up to five trailing reference-only candidates beyond the ten consumable positions; never consume them.
- Keep fixed memory-page chrome bounded. Put conditional errors, repair/backfill actions, decisions, and progress in a scrollable on-demand maintenance surface so tier detail and editors retain usable height.

## Stop Conditions

Do not report completion while persisted compatibility, continuity checks, failure preservation, stale-source safety, and relevant tests remain unknown. Record untested real-model and device flows in handoff instead of claiming them complete.
