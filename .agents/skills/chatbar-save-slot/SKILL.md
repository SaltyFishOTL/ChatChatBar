---
name: chatbar-save-slot
description: Maintain ChatBar conversation SaveSlot creation, listing, loading, import/export, v8 streaming packages, media inclusion policies, legacy schema compatibility, and transactional restore. Use when changing or diagnosing chat archives, `.cbsave` files, archive memory use, missing archived images/audio, or SaveSlot progress and cancellation.
---

# ChatBar SaveSlot

Keep archive size independent from peak app memory. Treat SaveSlot as a cross-store restore transaction, not one large serialized object.

## Entry Points

- Models and legacy inline fields: `app/app/src/main/java/com/example/chatbar/data/local/entity/SaveSlot.kt`.
- Summary persistence and legacy raw export: `data/repository/SaveSlotRepository.kt`.
- v8 package creation, validation, import/export, and media materialization: `domain/chat/SaveSlotPackageStorage.kt`.
- Chat orchestration: `ui/chat/ChatViewModel.kt`. Raw-file undo and boot recovery: `domain/chat/SaveSlotRestoreJournal.kt`.
- Image/audio choices, progress, cancellation, and document pickers: `ui/chat/ChatSettingsDialog.kt`.
- Streaming entity replacement primitives: `data/local/JsonFileStorage.kt`, `data/repository/ChatRepository.kt`, and `domain/rag/RagRepository.kt`.
- Voice file restore: `domain/voice/FishAudioStorage.kt`; use `chatbar-fish-audio-voice` when voice ownership changes.
- Image metadata/display behavior: use `chatbar-image-generation-runtime`.
- Long-term-memory snapshot semantics: use `chatbar-long-term-memory`.
- Home duplication: `domain/chat/SessionCopyService.kt` settles pending reply cleanup before reading voices and RAG, then uses a temporary original-media/audio package without adding a SaveSlot. It copies `ChatSession` settings directly, remaps message/image-anchor/RAG references through `SessionCopyPolicy`, preserves session-scoped source-turn/version identities, restores independent memory nodes and voice anchors, and removes the temporary package. Only current memory is copied; SaveSlot lists and memory revision history are not duplicated.

All abbreviated source paths are under `app/app/src/main/java/com/example/chatbar/`.

Whole-app .cbbackup is independent; use chatbar-app-backup. Per-session archive selection retains inline/v8 SaveSlots and their own media independently of current-chat image/voice choices; the chooser labels this distinction and has a global archive toggle. Package source handles may be canonical; .cbbackup uses the selection's declared save_slot_packages/<fileName> entry rather than computing it relative to a filesDir alias. Scoped replacement/incremental restore rewrites selected nested identities/proofs and v8 JSONL into mapped packages, preserving original media bytes and updating packageRef.byteLength. Unselected archives of matched local sessions remain local, including their original package files; explicitly selected empty archive families clear old rows. Memory histories follow the selected session without changing the current-only SaveSlot snapshot contract. SaveSlot create/import/load and session copy hold LocalDataMaintenance across complete transactions.

## Package Contract

- `playerAvatar` and `playerImageProfile` preserve session overrides. Hold the source avatar against retirement while writing its package bytes; validate its reference separately from the v8 message/background `imageCount`. Materialize it inside the restore transaction. NONE image policy and a missing inactive local image omit the image while keeping the source and character reference. Missing active images fail image-inclusive saves. Session copy and pre-rebind snapshots share this package policy.
- SaveSlot save/delete also settle registered player-avatar retirement candidates. An inline local image reference retains the original until its last owner is removed; packaged media remains independent. Do not deserialize legacy archive bodies just to discover cleanup candidates: retain through the existing streaming resource scan.

- Schema 8 uses a ZIP `.cbsave`: `manifest.json`, line-delimited `messages.jsonl`, `rag.jsonl`, optional `voices.jsonl` and `voice_anchors.jsonl`, and media beneath `media/images/` or `media/audio/`. Voice anchors carry the exact written reply layout and are keyed by the archived session, message, and stable version. Importing into another session changes the outer owner and rebinds archived layout during restore. `.cbbackup` merge remaps both message and voice-anchor owners inside the package.
- Keep manifest lists empty for v8; `SaveSlotPackageRef` owns counts and package metadata. Old schema 1–7 remains inline JSON and decode-compatible.
- Summary listing must parse only lightweight top-level fields. Do not deserialize old Base64 media to show the SaveSlot list or export an unchanged legacy archive.
- Detect import format from stream bytes, not filename or MIME type. Export v8 as `.cbsave`; retain legacy JSON export.
- Use consistent owner IDs from the decoded legacy memory graph for same-session HEAD withholding. Older inline import and re-export can replace the archive header with the destination ID. If the graph has no owner or owners disagree, restore the snapshot without inheriting the destination's withholding. Validated v8 packages use the original manifest owner.
- Validate manifest version, duplicate/blank IDs, declared counts, and every media reference before replacing target-session data.

## Bounded-Memory Invariants

- Stream messages and RAG one record at a time; keep only a small repository batch in memory.
- Stream original images/audio with a fixed buffer. For compressed images, decode and recycle one sampled bitmap at a time; identify GIF87a/GIF89a with a bounded six-byte read and keep its bytes original, including imported/restored `.img` avatars. Static non-GIF images retain the normal compression path.
- Never rebuild package media as Base64, a whole ZIP byte array, or one in-memory message list.
- `SaveSlotImagePolicy.NONE` must not read image bytes. Preserve one omitted-image token per attachment so stored attachment indexes and metadata links survive restore; these tokens are not visible attachments.
- Transform `ChatMessage.images` and matching `generatedImageMetadata.imagePath` together for every image policy.

## Restore and Ownership

- Validate the package before replacing session state. Inline and v8 restores take an exclusive local-data lease and record touched JSON files and new media in a local undo journal. An interrupted journal rolls back before repositories open, including voice anchors and memory revision history. Reload chat and voice caches after an in-process rollback. Remove replaced media only after committing the journal.
- Settle any durable deletion intent for the session before restoring a snapshot under the same message IDs. For automatic RAG affected by pending reply cleanup, validate archived current-format chunk content against the restored active messages before authorizing it to survive retry. Preserve manual chunks and keep legacy automatic formats eligible for explicit rebuild.
- Remap restored message session IDs, RAG IDs, voice IDs, image paths, metadata paths, and background path to the target session. Stop queued and active voice playback before replacing messages in both restore routes.
- Persist replacement records before deleting old owned media. Legacy and v8 reads reuse reply-media ownership scans for current messages, backgrounds, other surviving references and legacy archives. The final media check runs after publication with cancellation disabled. Failed cleanup leaves the newly read conversation available and reports the remaining files. On pre-commit failure or cancellation, delete only files created by that attempt.
- Never delete external files. Package deletion may target only the deterministic app-private SaveSlot package path.
- SaveSlotRepository records pending deletions, removes the JSON record successfully, and then deletes its package. Startup retries unfinished package cleanup.
- Restore only the current long-term-memory snapshot. Do not archive histories, running jobs, coordinator state, or stale runtime progress.
- `automaticImageGenerationEnabled` is a default-false manifest/session setting. ChatViewModel writes it at SaveSlot creation and restores it in packaged and legacy paths; loading history never triggers automatic images.
- SaveSlot schema 8 and legacy restore carry `storyOutlineEnabled`, `storyOutline`, and `storyOutlineCoreTone` with true/null/empty defaults. Capture/restore normalize UPDATING to IDLE. `SessionCopyPolicy` preserves the unrendered tone and remaps the outline's `basedOnMessageId`. Loading an archive cancels current outline work and restores the stored outline and tone without scheduling a new run.
- `novelAiNaturalLanguageMode` is also default false in session/manifest JSON; preserve it at creation and both restore paths independently of the selected NovelAI model, so switching back to V5 restores the preference.
- `thinkingOverride` is an optional nullable session/manifest setting (`null` = follow model, omitted from JSON when null); SaveSlot creation captures it and both packaged and legacy restore paths apply `slot.thinkingOverride` (resetting to `null` when loading older archives without the field) alongside `modelId`.
- `narrativeMode` defaults to FOCUS in session/manifest JSON. Create and both restore paths retain it; restore/rollback use `ChatRepository.updateSession(..., restoreNarrativeMode = true)` because ordinary updates preserve the latest mode. `ChatMessage.narrativeMode` and `alternativeNarrativeModes` travel with message JSON/JSONL and session copies; explicit null records generation with modes disabled, while absent legacy fields/items default to FOCUS. The disabling switch belongs to global AppSettings, not a SaveSlot; loading a slot does not change it.

## UI and Lifecycle

- ChatScreen hides/disables regeneration in whole-message/segment menus during archive work. ChatViewModel checks admission before and after reading the target. Completed and stopped regeneration can append only to the original message snapshot in the original timeline revision. A later restore cannot receive the old completion, even when it restores an identical row. Keep normal response cleanup after that stale-result rejection.
- Session settings retain a dedicated 存档 tab. Before loading, the settings host resolves pending parameter drafts through save/discard/continue, then rebases on restored session values; switching tool tabs alone keeps parameter drafts.

- Default new SaveSlot to no images. Offer compressed and original policies explicitly; audio inclusion is independent.
- Keep creation, loading, import, and export progress visible and cancellable. Do not dismiss the dialog before a long operation reports completion or failure.
- Chat bubbles and image preview lists skip restored omitted-image tokens, including previously imported archives. Omitted-image-only messages render no bubble or metadata row; mixed messages retain text/voice and original attachment block indexes. A missing included resource is an archive validation failure.
- Startup cleans only abandoned `.part` package stages. Create/import hold process-wide canonical-path ownership from before opening the stage through validation/publication; all storage instances sharing a root honor it, including closed-stream windows. Release ownership on success/failure/cancellation. Complete packages (including dot-prefixed opaque IDs) and other hidden files are not partials.

## Review Checklist

1. Trace one message, generated-image metadata record, background, voice, RAG chunk, and memory snapshot through create → export → import → restore.
2. Check cancellation before materialization, during media copy, and during transactional replacement.
3. Check schema 1–7 listing/export/load separately from v8.
4. Verify default no-image, compressed-image, original-image, and audio-off paths without increasing peak memory with archive size.

- Normal character rebinding reuses ChatViewModel.captureSaveSlot to persist an original-media/audio recovery archive before ChatRepository.rebindSession checks the exact captured latest session. Only characterCardId and timedWorldInfo change; history, memory, recordings and other settings remain. A failed stale-state rebind retains the already committed recovery archive. SaveSlot carries per-card characterParticipation and auto-pause state for restoration; archive summaries stream chatBackground to protect referenced gallery originals without loading message arrays.
