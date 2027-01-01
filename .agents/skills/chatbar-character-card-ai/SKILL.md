---
name: chatbar-character-card-ai
description: Maintain ChatBar character-card AI workflows. Use when changing AI auto-fill, AI rewrite, image-to-appearance fill, rewrite candidate preview, apply candidate behavior, text diff display, generated cover or per-character avatar candidates, character-card merge/materialize logic, or related service tests.
---

# ChatBar Character Card AI

Keep AI role-card work narrow. Read these files before broad search.

Use chatbar-model-request-runtime for provider parameters, model fallback, authentication, or streaming transport. Use chatbar-image-generation-runtime for shared NovelAI HTTP generation, retry, metadata, regeneration, and file lifecycle. Use chatbar-fish-audio-voice for character voice binding, transfer, availability, and generation behavior. Keep card candidate/apply policy in this skill.

## First Read

- UI dialog, candidate preview, diff display: `app/app/src/main/java/com/example/chatbar/ui/character/CharacterEditScreen.kt`
  - Search anchors: `CharacterAutoFillDialog`, `CharacterRewriteDialog`, `AutoFillDraftPreview`, `RewriteCandidatePreview`, `RewriteDiffPreview`.
- UI state, generation triggers, candidate apply, cover handoff: `app/app/src/main/java/com/example/chatbar/ui/character/CharacterEditViewModel.kt`
  - Search anchors: `generateAutoFillDraft`, `generateRewriteDraft`, `applyAutoFillDraft`, `applyRewriteDraft`, `generateRewriteCoverImageCandidate`, `generateCharacterAvatar`, `buildRewriteDiff`.
- Generation, parsing, materialization, merge: `app/app/src/main/java/com/example/chatbar/domain/card/CharacterAutoFillService.kt`, `CharacterRewriteService.kt`, `CharacterAppearanceImageService.kt`.
- External research modes, URL validation, webpage retrieval, cleaning, and brief generation: `app/app/src/main/java/com/example/chatbar/domain/search/SearchModels.kt`, `ManualWebPageRetriever.kt`, `CharacterResearchService.kt`, `ResearchCleaner.kt`, `LlmResearchBriefSummarizer.kt`.
- Tests: matching `CharacterAutoFillServiceTest.kt`, `CharacterRewriteServiceTest.kt`, and `CharacterAppearanceImageServiceTest.kt` under `app/app/src/test/java/com/example/chatbar/domain/card/`.

## Domain Rules

- Structured `CharacterDialog` edits `CharacterInfo.imagePrompt` through shared `NovelAiTagInput`, a pinned `NovelAiTagAssistanceBar`, and `NovelAiFullscreenTagEditor`. Keep cursor/selection in TextFieldValue, global translation consent and offline catalog completion shared with regeneration. Hide the character dialog during fullscreen; only confirmation updates the unsaved character draft. Regression: `CharacterPromptEditorTest`.

- Fill, rewrite and image-to-appearance ViewModel jobs each own an `AiStreamProgress` observer, rendered by `AiStreamProgressPanel`. Nested image understanding, research planning/briefs, generation and JSON repair stream into the same operation panel without mixing reasoning into parsed JSON. Appearance and character JSON repair now use streaming completion. Optional research failures preserve the existing continuation policy but publish the cause; cancellation/refusal must propagate.

- Fill/rewrite/appearance requests declare CHARACTER_FILL, CHARACTER_REWRITE or CHARACTER_APPEARANCE; repair uses stage REPAIR. Nested research and retries share AiTaskRun. Fill and rewrite keep partial previews but reject terminal errors before checkpointing or repair, with the CHARACTER_FILL exception below. Research refusal/cancellation propagates through CharacterResearchService and LlmResearchBriefSummarizer without producing fallback facts.

- Auto-fill and rewrite search planning, research-brief cleaning, and final generation share the corresponding dialog's selected model, or the default chat model when unset. Both `CharacterAutoFillService.buildResearchBrief` and `CharacterRewriteService.buildResearchBrief` pass their resolved generation model directly.
- Auto-fill reference images support batch selection and append through `GetMultipleContents`; numbered previews define request order. `copyReferenceImages` copies each batch sequentially and rolls back that batch on failure. `generateAutoFillDraft(imagePaths)` includes the ordered paths in its retry signature and encodes them in order. Multimodal requests retain that order; linked vision models describe images sequentially. Dialog disposal cleans all retained reference images; list changes must not delete images still retained.
- Auto-fill generation and JSON repair defer output-token limits to `ModelConfig` (including custom output-token fields); they no longer impose 6000 tokens. For CHARACTER_FILL generation and repair only, a final `content_filter` without explicit refusal can yield a manual candidate through `requestAutoFillOutput` if the full response decodes as one nonempty draft (optionally fenced). Never extract nested objects, close missing delimiters, checkpoint filtered text or send it to repair. Explicit refusals, length and transport errors stay terminal. Regression: CharacterAutoFillFilterTest. Partial output stays in the preview; prepared research remains reusable. Only successfully completed raw output is checkpointed for JSON repair retries. Repair has explicit progress status and a stage-specific truncation error.
- If AI output seems wrong, first inspect service parsing/materialization and UI merge paths.
- Preserve data: applying a candidate mutates in-memory edit fields only; saving remains separate.
- Clearing a character draft must also reset the cached editor fields from the latest saved card (or blank state for a new card), before returning to the caller. Keep pending autosave cancelled while resetting; same-process reopen must not expose discarded values. Regression: `CharacterDraftDiscardTest`.
- Dirty comparison normalizes the saved card's default negative Prompt the same way as the editor's effective value; expanding a blank default on load/reset must not recreate an unchanged draft. This comparison does not rewrite the stored Prompt.
- Saving a card materializes draft assets into persistent storage and retires only frozen, unreferenced files. Editor retries use the same retirement ID. Persisted references and remaining draft namespaces protect shared files. After a successful save, `CharacterEditViewModel.saveCharacterCard` re-syncs its editable state (`avatar`, `chatBackground`, `charactersList`, `documentsList`) from the persisted card, so a later save in the same session never references deleted draft paths; save re-entry is guarded by `_isSaving`, and `materializeCharacterAssets` failures surface as a `_indexingStatus` error instead of crashing.
- Structured cards can enable `mergeCharacterInfo`. `CharacterUnifiedInfoPolicy` seeds blank `unifiedInfo` from the eight preserved fields. Switching back changes which text is sent. Chat, world-book scans, supporting AI inputs and conversion use the active representation. AI fill fills blank combined prose. Rewrite carries current combined prose as `profile` in its existing protocol, preserves it on unchanged patches, and previews the merged result.
- `CharacterAppearanceImageEditor` keeps the reference thumbnail, route, progress and two editable result fields in one card. Retry reuses the same temporary file and preserves both edits on cancellation or failure. A successful result replaces the candidate fields. Apply uses the live fields, replacing only nonblank split values or appending labeled sections to `unifiedInfo`. Dismiss/apply clean the temporary source; the person still needs to be saved.
- Treat `CharacterInfo.fishAudioVoice` as user-owned configuration. Auto-fill/rewrite output must not create, clear, or replace it; materialization and merge must preserve the current binding for retained character IDs.

## Rewrite Model

- `CharacterRewriteService.rewriteStreaming` returns a materialized draft. In split mode it fills omitted existing fields. In merged mode it keeps body omissions as patches so hidden split fields never overwrite the combined prose.
- `mergeInto(current, draft)` is source of truth for post-apply card content.
- Existing structured characters must keep stable `id`; new characters get generated ids; deletions use `deleteCharacterIds`. Draft entries with missing or unknown `id` first name-match (case-insensitive) existing non-deleted characters as patches; redundant duplicates of an already-matched character are dropped, unmatched visible entries become additions. Both rewrite Json configs coerce `null` lists and tolerate trailing commas.
- Diff UI should compare `buildCurrentCard(markDirty = false)` against `mergeInto(current, draft)`, not raw AI JSON.
- Current, auto-fill, and rewrite cover actions open `CharacterCoverRequestDialog` with optional image content and editable special requirements. First open loads `NovelAiStudioRepository.loadDraft().extraRequirement`; retries retain the submitted fields and never overwrite Studio. Both fields reach the existing `PromptTemplates.novelAiImagePromptCharacterCard` manual-requirement builder. Resume requires unchanged card content (excluding volatile identity/timestamps), requirements, target image model, and ratio; only final image bytes qualify for save-only retry.
- Cover previews use Fit and shared full-screen viewing. `CharacterCoverImageUiState.avatarPath` holds an optional PNG crop in generated-image storage, so saving the card before applying a candidate cannot delete its crop with the editor draft directory. Applying a cover/candidate uses that crop for `avatar` and the complete generated image for `chatBackground`. Crop alone never applies the candidate; replacement/discard cleans the owned crop with its candidate.
- Per-character avatar candidate bypasses AI Prompt design and tag research. `CharacterAvatarImagePolicy` directly builds `card style + CharacterInfo.imagePrompt + PromptTemplates.CHARACTER_AVATAR_NAI_POSITIVE_PROMPT`; freeform mode uses the manual positive Prompt as source. `novelAiCharacterAvatarNegativePrompt` appends `CHARACTER_AVATAR_NAI_NEGATIVE_PROMPT` to the effective card negative. Both avatar-specific texts live together in PromptTemplates; empty dedicated negative adds nothing. Output remains fixed NovelAI Small Square `512x512`.
- Avatar debugging displays only final NovelAI positive Prompt. Avatar generation requires NovelAI credentials but does not require the default image-design model/API key.
- Failed cover retries reuse completed Prompt design. Failed avatar retries rebuild the deterministic Prompt plan; if NovelAI already returned a final image and only saving failed, retry saves those bytes without generating again. Changed avatar inputs, negative Prompt, or fixed size invalidates its checkpoint.
- Auto-fill/rewrite failure retry inherits completed image understanding, research plan, prepared research, and final raw output, then resumes from the next unfinished phase without clearing prior results. Cleaned source excerpts remain only until an AI-organized research brief succeeds; that brief then replaces the excerpts in UI state, checkpoints, and final card-generation input. If brief JSON parsing fails (or the brief AI call throws with partial output), `LlmResearchBriefSummarizer.rawOutputFallbackBrief` keeps the full sanitized AI raw text as the brief facts with a `CHARACTER_RESEARCH_BRIEF_RAW_FALLBACK_NOTE` note; `CharacterResearchService` uses that raw brief instead of cleaned webpage excerpts and keeps `briefFailureReason`/`briefRawResponsePreview` visible in the debug snapshot and progress status. Cleaned-source `ResearchCleaner.fallbackBrief` now runs only when the AI produced no usable output at all.
- Encyclopedia research plans accept at most 30 queries. `CharacterResearchService` searches, extracts, and AI-cleans them in batches of 10, then combines and deduplicates each batch brief for both auto-fill and rewrite; manual-page and reference-document sources join the first applicable cleaning batch.
- Auto-fill and rewrite use a role-card-specific 600-second inactivity read timeout for final generation, JSON repair, encyclopedia planning, and research-brief cleaning. Keep the shared chat/default timeout unchanged; user cancellation must still cancel the active request immediately.
- Candidate dialogs expose a separate final-result retry. It clears only final raw output while retaining prepared research/image context; normal generate starts a fresh pipeline. Changed input, source image, reference document, research options, or current card content invalidates reuse; switching the generation model does not (research output is model-independent and the final step always re-runs with the current model).
- Resume reuse is gated by a content signature in `CharacterEditViewModel` (`generateAutoFillDraft`/`generateRewriteDraft`) that excludes card-level `id`, `createdAt`, `updatedAt`, and the selected model: `buildCurrentCard` falls back to a fresh random UUID and timestamps for new cards on every call, so any of these fields in the signature would make resume never match. The resume decision is visible as a progress line and logged under the `CharacterEditResume` logcat tag.
- Auto-fill and rewrite dialogs separately persist `CharacterResearchSourceMode` in `AppSettings.characterAutoFillResearchSourceMode` and `characterRewriteResearchSourceMode`. Modes are `NONE`, `ENCYCLOPEDIA_SEARCH`, `MANUAL_URLS`, and `ENCYCLOPEDIA_SEARCH_AND_MANUAL_URLS`; changed mode or normalized manual URL list invalidates prepared retry context.
- Manual URL input accepts up to five transient HTTP(S) URLs and reads only those pages through `HttpManualWebPageRetriever`. `MANUAL_URLS` never calls search planning or `SearchBackend.search`; combined mode runs both encyclopedia planning/search and manual retrieval, then merges both source sets. URL text and fetched page content are not persisted. Partial page failures remain visible; combined mode may continue with encyclopedia results, but no usable source across selected paths stops generation. Prepared-source retry skips downloading and searching again.
- Auto-fill and rewrite accept one transient TXT/MD/JSON reference document. `RagCharacterReferenceDocumentRetriever` matches user input plus current card against temporary document chunks, retrieves Top 20, then `CharacterResearchService` sends those hits through the same `ResearchCleaner`, brief summarization, checkpoint, and final-generation flow as encyclopedia results. Uploaded reference documents are not added to the card document library or persisted. Changed document content invalidates prepared retry context; document RAG failure must remain visible and stop generation instead of silently generating without the requested source.
- `CharacterInfo.appearanceImage` means character-owned chat/Moments avatar. It must not enter chat-model image understanding or character appearance text.
- Per-character image-to-appearance fill uses the current default chat model when multimodal; otherwise it requires that model's exact linked multimodal `visionModelId`. Results stay as an explicit appearance/clothing candidate until apply.

## Workflow

1. Read First Read files matching request.
2. Identify affected path: auto-fill, rewrite, apply, diff, cover, or tests.
3. Prefer local helpers and existing UI kit before adding new abstractions.
4. Add/update JVM tests for service, parser, materialization, or merge changes.
5. For UI-only behavior, compile and run CI-equivalent UI checks.

## Verification

Run from `app/`:

```powershell
.\gradlew.bat :app:compileDebugKotlin --rerun-tasks
powershell -ExecutionPolicy Bypass -File .\ci.ps1 -SkipAssemble
```

If an Android device is connected, use `chatbar-emulator-test` data-preserving install flow.

- CharacterCard.defaultImageGenerationSettings is user-owned, persisted through drafts/import/export and untouched by AI merge. Its collapsed advanced editor includes model/sampler/steps/CFG/rescale/V+. Cover/avatar requests apply it; avatar retry signatures include effective model and profile so stale completed images cannot satisfy changed settings.
- Character PNG export and preset dependency restoration are mapped in chatbar-character-card-transfer.
