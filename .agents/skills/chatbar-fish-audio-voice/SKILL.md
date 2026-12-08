---
name: chatbar-fish-audio-voice
description: Maintain ChatBar Fish Audio voice generation across API credentials, voice-library search and preview, character voice bindings, AI tag generation and text confirmation, stable message anchors, concurrent TTS, local audio persistence, playback, SaveSlot/card transfer, cleanup, and chat UI. Use when changing or diagnosing Fish Audio settings, model listing, TTS requests, voice generation progress or cancellation, speaker matching, generated voice messages, autoplay order, ExoPlayer crashes, or voice migration and export behavior.
---

# ChatBar Fish Audio Voice

Keep voice generation independent from chat text, prompt context, and long-term memory. Read the smallest matching path first.

Use `chatbar-model-request-runtime` for shared auxiliary-model resolution or SSE transport, `chatbar-background-work-runtime` for foreground leases, `chatbar-character-card-ai` for auto-fill/rewrite merge behavior, `chatbar-shadcn-compose` for UI changes, and `chatbar-emulator-test` for device playback verification.

## First Read

- App wiring: `app/app/src/main/java/com/example/chatbar/ChatBarApp.kt`.
- Settings and credentials: `data/local/entity/AppSettings.kt`, `data/local/entity/ChatSession.kt`, `data/security/FishAudioCredentialStore.kt`, `ui/manage/GlobalSettingsScreen.kt`, `ManageViewModel.kt`, `ui/chat/SessionSettingsContent.kt`, and `ChatSettingsDialog.kt`. Both settings surfaces group voice controls under 语音与朗读; the global credential editor saves independently.
- Voice bindings and transfer: `data/local/entity/CharacterCard.kt`, `domain/card/CardTransferModels.kt`, `CharacterCardTransferService.kt`.
- API and models: `domain/voice/FishAudioModels.kt`, `FishAudioService.kt`.
- Tagging and orchestration: `domain/voice/FishAudioTagService.kt`, `FishAudioGenerationCoordinator.kt`, `domain/prompt/PromptTemplates.kt`.
- Anchors and persistence: `domain/voice/VoiceAnchorPolicy.kt`, `data/local/entity/FishAudioEntities.kt`, `data/repository/VoiceMessageRepository.kt`, `domain/voice/FishAudioStorage.kt`.
- Playback: `domain/voice/VoicePlaybackController.kt`.
- QQ services respect ChatBarApp.backupStartupReady; stale notification actions during startup promote then exit with a retry message.
- QQ voice experiment: `domain/voice/qq/`, `AndroidManifest.xml`, and `res/xml/qq_voice_accessibility_service.xml`.
- Chat and character UI: `ui/chat/ChatScreen.kt`, `ChatViewModel.kt`, `ui/components/ChatBubble.kt`, `ui/character/CharacterEditScreen.kt`, `CharacterEditViewModel.kt`.
- Save/restore and deletion: `data/local/entity/SaveSlot.kt`, `domain/deletion/DeletionCoordinator.kt`.
- Tests: `domain/voice/FishAudioRequestFactoryTest.kt`, `FishAudioTagPolicyTest.kt`, `VoiceAnchorPolicyTest.kt`, `domain/card/CharacterFishAudioSerializationTest.kt`, and SaveSlot serialization tests.

All abbreviated source paths are under `app/app/src/main/java/com/example/chatbar/`; tests are under `app/app/src/test/java/com/example/chatbar/`.

## Ownership and Isolation

- Keep generated voice records outside `ChatMessage`. Chat prompt assembly, RAG, source fingerprints, and long-term memory must continue reading text and existing image fields only.
- Home session copying snapshots voice anchor states by source session and message IDs, then restores them under fresh message IDs/session ID via `VoiceMessageRepository.snapshotAnchorsForMessages/restoreCopiedAnchors`. Normalize message alternative versions before changing message IDs; preserve version and segment anchor IDs inside their new message namespace. Copy audio through SaveSlot package materialization.
- Whole-app prepared restore uses domain/backup/BackupMergeIdentity.kt and BackupMergeEngine.kt to rebind voice session/message/character IDs and anchor filenames. Preserve remote Fish binding/model IDs, alternative versions and segment anchors; copy original audio into an independent owned directory. Its global/per-session voice choice is independent from images and SaveSlots; an unselected voice family stays local on update or scoped replacement, together with local-only owning messages. Explicitly selected empty voice families clear old rows.
- Preserve generated voice history after character deletion, card replacement, speaker-tag edits, or later voice changes. Historical records use generation-time character, voice, and Fish-model snapshots.
- Keep original bubble text in `GeneratedVoiceMessage.sourceText` for anchors and store the tag-free translated/original synthesis snapshot in `synthesisText`; old records fall back to `sourceText`.
- Delete voices only with their owning message/version/session, explicit voice deletion, or failed replacement cleanup.
- Keep Fish keys in Android Keystore; card/SaveSlot exports omit keys. Whole-app .cbbackup is the explicit exception: readForBackup refuses undecryptable ciphertext; replaceFromBackup reencrypts with destination Keystore. Never log credentials or save blank values.
- Gate new voice selection and generation on a configured Fish key. Keep existing local voice playback and deletion available without the key.

## API and Voice Binding

- Keep community and personal libraries on `GET /model` with explicit `self`, pagination, title/tag/language filters, and sort mapping.
- Keep TTS on `POST /v1/tts` with Bearer auth, `model` header, `reference_id`, MP3, and 64 kbps.
- New/missing settings default to `s3-pro-free` (official fair-use tier). `FishAudioTtsModels.requestModel` is the request boundary: map saved `s2.1-pro-free` free intent to `s3-pro-free` without rewriting stored settings; reject blank/unknown IDs rather than sending Fish’s paid default. Explicit supported paid choices remain paid and are labeled. S1 is blocked from 2027-01-01 UTC after its announced retirement instead of accepting the server’s automatic S3 routing. Legacy voice bindings/audio snapshots are not migrated.
- Character synthesized preview and chat generation/regeneration resolve through `VoiceGenerationPolicy`; both service TTS paths validate again at the request factory. Keep latency `normal`; never send `low` for S3 free or change model on 429/retry. The service supplies `beforeRequest` to `retryRejectedVoiceTts`, revalidating the immutable header immediately before every attempt after permit/backoff waits; expiration/guard failures are terminal. The factory captures canonical model intent in a typed request tag. FishAudioTtsExecutionPolicy appends a network interceptor on a copy of the supplied client (same dispatcher/pool), checking that intent, exact single model header and current eligibility after internal queues/connection waits and before every actual exchange/follow-up. Fail with IOException, without changing models or retrying policy failures. Retain early factory and retry checks; they do not replace this final check. Official sample downloads and cached/local playback do not trigger synthesis. Global settings and the preview hint expose billing intent. Supported non-S1 models keep bracket cues; do not rewrite old tagged text or stored audio.
- Do not synthesize paid previews solely because a model lacks an official sample. In the character picker, synthesize only when the user supplies explicit preview text; cache the first generated clip per voice for that picker session and delete generated preview files on close or selection. Previewing never binds a voice; only explicit selection mutates the character draft.
- Store a non-sensitive `FishAudioVoiceBinding` snapshot on each `CharacterInfo`.
- `CharacterDialog` exposes the same voice picker in structured and freeform modes, outside the structured-only profile fields. Freeform users bind voices through 人物头像册; both modes retain `CharacterInfo` IDs/bindings and use `VoiceGenerationPolicy` name matching. `CharacterRow` displays the bound voice title.
- Preserve `fishAudioVoice` through character-card copy/import/export/community transfer and AI auto-fill/rewrite materialization. AI output must not create or overwrite it.
- Treat inaccessible private bindings as unavailable. Never substitute another voice silently.

## Tagging and Confirmation

- Translation and tags explicitly declare VOICE_TRANSLATION/TRANSLATE and VOICE_TAGS/TAG contexts. The shared text transport adds neutral confirmation; Fish TTS itself never receives message-role wrappers. Failed auxiliary output remains an error batch and cannot reach synthesis.

- Generate tags only for assistant `DIALOGUE` and `THOUGHT` segments with one unique speaker match and a bound voice.
- Tag requests use the matched person's `unifiedInfo` as speaking context when the structured card merges character information. Other cards use `speakingStyle`.
- Resolve `voiceTagModelId = null` to the current session model. Treat an explicit stale model as disabled; never fall back.
- Call the shared streaming text service with the selected model thinking/effort/output parameters intact. Keep prompts in `PromptTemplates`.
- Translation/tag requests retain explicit selected-model output limits and the existing batch cancel action. Server-reported truncation still fails the batch before TTS; no partial-JSON/plain-text fallback.
- Treat `ChatSession.voiceLanguage = null` as original-language synthesis. When configured, translate each target through the resolved voice tag model before tag generation; audiobook mode still translates but skips tags.
- Validate translation JSON IDs, duplicates, omissions, unknown IDs, unknown fields, and blank results. Never fall back to original text after translation failure.
- Validate strict JSON IDs, duplicates, omissions, unknown IDs, tag syntax, and unchanged spoken text separately.
- Translation/tag decoding accepts a complete backtick/tilde JSON fence and leading BOM through `VoiceJsonEnvelope`; preserve raw output and reject partial JSON, multiple objects, trailing prose and unknown fields. Auxiliary requests share two slots; `retryVoiceAuxiliary` in `VoiceResponsePolicy.kt` retries transport failures up to three failed requests and wholly unusable/truncated/empty output up to two failed outputs with independent budgets. Keep refusal/cancellation terminal and retain partial successes without regenerating them. `VoiceRetryExecutionTest` covers actual retry counts, independent budgets, Retry-After, terminal errors and cancellation during backoff.
- Use fixed parenthesized S1 tags and bracketed S2 cues.
- Keep S1 fixed tags in official English. Make each S2 natural-language cue match the language of the synthesis text it controls.
- Strip dialogue and thought bubble borders from target text and assistant-response context before auxiliary translation or tag calls; preserve dialogue direction as plain context.
- Never send original text directly to Fish after tag failure.
- When legal AI output changes spoken text, enter `AWAITING_TEXT_CONFIRMATION`; show original/proposed text and wait for explicit use/reject.
- Release the foreground-work lease while awaiting user confirmation. Resume synthesis under a fresh lease after acceptance.
- Treat long-press regeneration text as already user-confirmed, but still validate Fish tag syntax.
- On regeneration, reuse only the confirmed synthesis/tagged text. Resolve the same character ID against the current card, then use its current voice binding and the current configured Fish model; fail visibly when unavailable and never fall back to the historical binding.

## Anchors, Files, and Lifecycle

- Give every assistant alternative a stable version ID. Scope anchor state and reconciliation by session, message, and version because imported archives can preserve the same message/version IDs across sessions. Read old anchor filenames by their recorded owner. Claim ownerless legacy anchors only when matching stored recordings establish one session. Reply cleanup deletes verified anchors before their voice records. An alternative removal journals the matching legacy anchor ID before clearing the recording's display anchor, and rechecks competing owners on retry.
- Reply deletion commits under the voice and message write locks, then requests voice job cancellation without waiting for it. Late results must pass the persisted version check. The recovery journal captures audio only for confirmed ownership. Keep inferred recordings and any recorded version ID, and clear the removed version's anchor. Recover an unassigned recording only with compatible text, segment kind, and speaker in one surviving alternative. Reassigning a previously assigned segment also requires its saved full-reply digest; whole-message recordings already compare the full spoken reply. Readback and SaveSlot restore recheck compatibility even when the recorded version ID still exists. Keep audio paths referenced by other recording rows or archives. Whole-message deletion can remove every voice for that message.
- Segment edits and deletion confirm the originating full message snapshot and offsets. A concurrent repair or candidate change requires reopening the action. Ordinary text edits keep version IDs. Clearing an assistant version's last text segment removes the version through the same voice and anchor cleanup as explicit deletion. Keep shared images with a surviving alternative, or give the remaining image-only message a fresh version ID. When no text alternative or image remains, use expected-snapshot whole-message deletion.
- Deleting a chat image preserves the row if any reply text, other image, or stored recording remains. Check recording ownership under the voice lock before committing a whole-row delete. Incomplete or stale voice caches cannot prove absence.
- Reconcile stable anchors after edits within one message version, using character-offset mapping plus monotonic segment matching. If an old recording lacks a version ID, use a uniquely matching old anchor snapshot or matching kind, speaker, and text to choose its alternative. Retain ambiguous recordings without a display owner. New TTS records carry confirmed generation-time ownership. Regeneration preserves the saved record's provenance and requires its original recording snapshot and version at commit.
- Preserve explicit target IDs for direct segment edits. Reattach a deleted target to the previous speakable segment, or make it a message-head orphan when none exists.
- Order voices by source segment order, then creation time. Allow multiple voices per anchor.
- Write downloads to `.part`, verify response length and parsable duration, then atomically replace the final MP3.
- On regeneration, persist the replacement before deleting the previous file. Preserve the old record/file on failure.
- Cancel and join voice batches before deleting a session. Reply deletion relies on the persisted version check and cancels message batches after commit.
- Removing the last reply alternative follows whole-message deletion; its audio cleanup uses the same surviving-reference check as a single-version deletion, including independent messages sharing that path.
- `ReplyRemovalCoordinator` resumes pending audio cleanup at startup and retries with backoff in the application scope. Scan records outside owner locks, validate revisions before removing records, and journal audio paths before unlinking them. Any staged replacement holds surviving content only and is cleared after the timeline commit.
- Clean stale `.part` and unreferenced owned audio without touching external files.
- SaveSlot v8 writes voice metadata and exact segment layouts as JSONL and copies each audio file through a bounded stream. Restore through `FishAudioStorage.restoreArchivedAudioStream`, remap globally owned voice IDs, and delete newly materialized files if pre-commit work fails. Older v8 packages have no layout entry. Recover those and inline legacy segment placements only when the archived recording and restored version establish owner, kind, speaker, and text. An inline recording with a recorded version and no anchor stays at message level. Base64 restoration is legacy schema 1–7 compatibility only. Keep character-card package compatibility for older versions.

## Concurrency, Progress, and Playback

- Share one five-permit TTS semaphore across all batches. Whole-message generation calls translation once when configured, then tags once when required, then synthesizes missing targets concurrently.
- `FishAudioService.awaitTtsResponse` uses `retryRejectedVoiceTts` for up to three attempts on explicit HTTP 408/425/429/5xx rejections, honoring Retry-After seconds/HTTP dates with exponential backoff and jitter while holding the slot. Retry diagnostics use the FishAudio log tag. Do not automatically replay ambiguous transport failures or failed audio downloads that may already have been billed.
- Persist successful targets during partial failure, but do not autoplay any partially failed or cancelled batch.
- Keep visible batch states for queued, translation/tagging streams, text confirmation, synthesis completion count/bytes, failure, and cancellation.
- Use shared `AiBackgroundWorkManager` only while model/TTS network work is active. Do not hold a lease for user decisions.
- Preserve autoplay order by session timeline and visual voice order. Later messages must not steal playback when earlier batches are pending.
- Discard autoplay intent when the originating ChatScreen is no longer resumed. Do not replay it on return.
- Manual and automatic playback both validate captured rows against the current active version and hand off to the player while holding the voice and message locks. Reply deletion removes only affected recording IDs from the player queue before unlinking files. Busy readback refuses new playback. Both SaveSlot restore paths stop and drain playback before replacing messages. Stop active playback when the originating ChatScreen leaves composition. App pause or stop alone only drops autoplay eligibility.
- A generation menu, including deferred narrator selection, carries its displayed reply snapshot and checks its active version and text before resolving generation. Switching alternatives and committing a new alternative on reply regeneration or Stop remove only recordings queued for the outgoing version. Explicit recording deletion and regeneration evict the affected recording before unlinking its old audio.
- Serialize every ExoPlayer call onto its application/main thread. Never call `stop`, media-item APIs, `prepare`, or `play` from the app IO scope.
- Manual taps on the current recording toggle pause/resume after the same current-row admission, retaining its actual playhead and queue. A completed automatic batch interrupted during admission remains pending until that manual outcome: only a successful current-row toggle retries it with fresh ownership checks; replacement, stop, departure or refused admission discard the interrupted intent. Unrelated batch completion must not revive it first. After a refused or invalid manual attempt discards interrupted heads, drain the remaining ready batches under the same request fence; do not strand a later completed batch. A different recording starts that recording and continues through later visible voices in the same message. VoicePlaybackProgressRuntimeTest covers the controlled admission window and cancellation/refusal boundaries.
- Publish Media3's real position/duration on its main thread; poll only during playback and cancel polling on stop/end. Seek only a matching current recording ID and audio artifact URI with a seekable known duration, preserving pause state. Key the progress gesture/callback lifetime by recording ID and audio path: regeneration keeps the ID but replaces its immutable file. Chat rows support tap/drag and accessibility seeking while playing or paused; a progress drag claims movement only after horizontal slop, while vertical intent cancels tap seeking and leaves timeline scrolling available; stale callbacks cannot move a replacement recording. Stop remains available while paused, and ChatScreen disposal still clears playback. No voice metadata or file is rewritten by playback controls.

## UI and Tutorial

- Keep voice progress cards visible near the composer rather than below a potentially long message.
- Put QQ-style voice bars below their anchor; when segmented bubbles are off, list all voices below the whole text bubble.
- Keep voice blocks independently selectable for long screenshots.
- Voice long-press supports tagged-text editing, regeneration, download to the public Download directory, deletion, and experimental standard-QQ native-voice sending. QQ sending uses a temporary state machine, exact `com.tencent.mobileqq:id/press_to_speak_iv` matching, notification-triggered accessibility hold, and dedicated media playback; it never mutates voice/message persistence. Require speaker output, nonzero media volume, user-selected chat and press-to-talk mode; clip at 50 seconds, never guess coordinates/text, and never claim delivery after releasing the button. Download names use the current rendered chat title plus the generation-time character snapshot and download time.
- Document every voice long-press action in the advanced tutorial. Keep basic setup, binding, generation, confirmation, and playback instructions in the basic tutorial.

## Workflow

1. Identify the owner: API, tag protocol, coordinator, anchor/repository, playback, transfer, or UI.
2. Reproduce from persisted state and exact batch phase before changing fallback or cleanup behavior.
3. Preserve isolation, historical snapshots, cancellation ordering, and foreground-lease boundaries.
4. Add focused JVM tests for request construction, tag parsing, anchor migration, or serialization.
5. Compile UI/shared changes, run CI-equivalent checks, then verify playback and background behavior on a release-signed device.

## Verification

Run from `app/`:

```powershell
.\gradlew.bat test
.\gradlew.bat :app:compileDebugKotlin --rerun-tasks
powershell -ExecutionPolicy Bypass -File .\ci.ps1 -SkipAssemble
```

With a connected physical device, use `chatbar-emulator-test` and the data-preserving release deployment. Reproduce playback with AndroidRuntime logs when investigating Media3 crashes.

## Stop Conditions

- Do not move voice metadata into `ChatMessage` or prompt/history inputs.
- Do not weaken strict tag parsing into hidden plain-text fallback.
- Do not access ExoPlayer from IO/background dispatchers.
- Do not hold foreground protection while waiting for user confirmation.
- Do not delete historical voice files because current character/card configuration changed.
