---
name: chatbar-moments
description: Maintain ChatBar's 朋友圈/Moments module. Use when changing the Moments root tab, moment generation policy, scheduler/background alarms, moment prompts, NovelAI handoff for moment images, moment storage, likes/deletion, unread red dots, debug generation, or moment image preview actions.
---

# ChatBar Moments

## Scope

Use this skill before editing 朋友圈 code or docs:

- `app/app/src/main/java/com/example/chatbar/data/local/entity/MomentEntities.kt`
- `app/app/src/main/java/com/example/chatbar/data/repository/MomentRepository.kt`
- `app/app/src/main/java/com/example/chatbar/domain/moment/`
- `app/app/src/main/java/com/example/chatbar/ui/moments/`
- 朋友圈 settings, root Tab wiring, unread badges, debug UI, or background alarm code
- 朋友圈 prompt builders in `PromptTemplates.kt`
- 朋友圈 image preview/save/share/set-card-image behavior

Also read `chatbar-novelai-prompt` before changing NovelAI prompt construction, `chatbar-image-generation-runtime` before changing shared image generation/regeneration behavior, `chatbar-background-work-runtime` before changing foreground-service/network protection, and `chatbar-shadcn-compose` before changing Compose UI.

## Product Rules

- Global `momentsEnabled` defaults false. When off, hide root 朋友圈 Tab and do not generate.
- Global `momentsImagesEnabled` defaults true (auto image generation). When off, or when NovelAI Token/image model is unavailable, posts are text-only and generated with the pure-text prompt.
- Character `momentsEnabled` defaults true. Existing persisted characters with explicit false stay disabled.
- Active gate: session has user/AI exchange within 48 hours.
- Generation has no repetition/progress judgment request. Historical checkpoint decisions and draft.shouldPost cannot veto valid nonblank text; scheduling switches, activity gate and daily limits remain unchanged.
- Generation phase sends role/card info excluding opening greetings, long-term memory, previous moment, and recent 3 full messages. Do not truncate message bodies.
- Multi-character card: moment AI chooses sender; no comment/reply simulation for other roles in MCP version.
- Moments are front-end immersion only. Do not enter chat mainline, write long-term memory, add comments, or add transfer-to-chat entry.
- Private moments show lock/`仅你可见`; base like count fixed 0.

## Scheduler Rules

- Candidate frequency: per enabled card defaults to every 2-13 hours and is user-adjustable in settings.
- When frequency settings change, delete only future pending schedule tasks and regenerate them with the new range; do not delete due/running/completed/failed history.
- Limits: per-card max 4 posts/day; global max 18 posts/day.
- Catch-up generation is not separately capped; process due scheduled items one by one.
- Count pending, completed, and failed tasks when enforcing daily schedule limits.
- Do not double-count a generated post and its linked task for daily limits; count orphan posts only for legacy/debug data without a task.
- Moments do not generate while app is not running. Do not use boot/package/alarm receivers to start generation in background.
- `MomentScheduler.runOnce()` is foreground/startup catch-up path: cancel legacy alarms, ensure schedules, process due tasks, then ensure schedules again.
- `ensureFutureSchedules()` creates real pending schedule records for preview/debug and scheduler preparation. It must not process due tasks.
- `ensureFutureSchedules()` must not schedule background alarms.
- Debug timeline may display next 12 hours, but do not silently change underlying schedule horizon without checking scheduler behavior.

## Fast Investigation Patterns

- Empty future preview: check global `momentsEnabled`, per-card `momentsEnabled`, active-session gate, pending task rows, preview window length, and daily limit counts before changing generation.
- Default enable changes require all layers: entity default, edit/create ViewModel initial value, JSON missing-field compatibility, and explicit persisted false preservation.
- Settings exposure changes require persisted `AppSettings`, domain normalization, scheduler/repository propagation, UI controls, and tests for old settings JSON.
- Frequency changes should invalidate future pending schedules only; keep due/running/completed/failed records as audit and limit history.
- Schedule limit bugs often come from counting linked task plus generated post twice; count linked task once and count orphan posts only for legacy/debug data.
- Dependent UI should gate on global feature enable while keeping the global switch always reachable.

## Prompt Rules

- Active completeMomentText calls use MOMENT_GENERATION; debug follows the same generation-only path. Legacy judge helpers/checkpoint fields remain decodable but are not invoked. Typed stream errors stop parsing; failed generation remains a visible failure/placeholder through existing orchestration.

- Moment copy resolves `session.modelId > global default chat`; image research/design resolves `session.imageModelId > global default image`. Scheduler, debug, retry and on-demand image entry points use this order and retain selected model parameters/thinking. Only the NovelAI rendering model has a character-card default. Existing resolver behavior for stale IDs remains in effect.
- Debug generation must expose full AI inputs and outputs.
- Moment copy: 0-60 Chinese characters, short, private, suggestive, like an accidental life fragment. Do not recap chat logs.
- Text-only posts (image gen off or no token) use `PromptTemplates.momentGenerationTextSystemPrompt` and target ~40-90 Chinese characters; `MomentGenerationService` picks the prompt and the `compactMomentText` hard cap (`IMAGE_MOMENT_MAX_LENGTH=60` / `TEXT_ONLY_MOMENT_MAX_LENGTH=150`) based on an internal `textOnlyPost` flag. Keep the hard cap well above the prompt's requested range so it only catches AI that does not follow instructions; never tune the hard cap to the target range (that would clip normal output). The pure-text prompt still emits a hidden `imageBrief` so on-demand image design can reuse `designForMoment`.

## Image Rules

- New scheduled/debug/retry/on-demand designs snapshot `MomentPlayerImagePolicy.resolve` from the owning card, its reliable source session and global player setting. A missing or other-card source cannot supply overrides; on-demand falls back to global, retry requires its own matching source, scheduler may use its existing same-card active-session fallback. Disabled profiles suspend inheritance. Card-person references remain card-scoped.
- Both `designForMoment` paths send only the identity roster to the scene writer. `MomentPlayerImageDesign` validates syntax and identity with one shared repair budget, preserving known scene/cast/positions on repair. A visible configured player alone gets a second, scope-limited caption request carrying fixed appearance; only `playerCaption` is consumed. Other reply fields cannot modify scene/NPCs. Before accepting the player-only dynamic caption, run the actual whole design postprocessor once and validate/deliver that same result (including debug rewrite records), with no pre-normalized simulation or second pass. Compare its player field against the actual saved negative terms with case/underscore/weight normalization only; positive rewrite rules must not rewrite or expand the unchanged negative restriction; conflicts share the existing single repair budget and never remove matching NPC words or rewrite saved appearance. This is a lexical guard, not a semantic image guarantee. Reject an original over-capacity character array before any identity repair, even if another field is malformed. Fixed positive/negative injection remains local after postprocessing. No profile keeps the old protocol; completed checkpoint plans and editable existing-image regeneration never re-resolve appearance.

- Moment AI outputs image intent/brief only. Automatic and text-only posts share `VISIBLE_PERSON_NAMING_RULE` with NovelAI scene planning for named people in `imageBrief`. This does not constrain post copy or force the sender into the picture.
- If NovelAI token is not configured, save text-only moment instead of failing image generation.
- NovelAI prompt design uses shared `NOVELAI_IMAGE_PROMPT_SYSTEM` via `PromptTemplates.novelAiImagePromptSystem(...)`.
- Do not add `NOVELAI_IMAGE_PROMPT_MOMENT_TEMPLATE` or feature-specific NovelAI system prompts.
- If moments need visual guidance, add only small modifiers: photo style, private/life-slice feeling, composition, candid/low-angle/door-gap/mirror/distant/phone snapshot when suitable.
- Text/image generation failure should create a visible placeholder moment with failure reason and retry action; do not hide primary failure with a success-looking fallback.
- Failed placeholders persist completed generation checkpoints. Retry resumes completed draft and NovelAI Prompt-design phases; old judge results are ignored.
- Generated images persist full `GeneratedImageMetadata`. Regeneration reuses `NovelAiImageRegenerationDialog`, exposes editable main/character/negative prompts, preserves original dimensions, and always requests a new seed.
- New moment images use `NovelAiImageSizePolicy.resolve(global novelAiImageAspectRatio, SQUARE)` across scheduled generation, checkpoint retry, debug, and on-demand generation. Pass the setting into `MomentGenerationService`; reject invalid nonblank ratios visibly. Blank settings retain the original square default; AI-chosen presets do not override this policy. Existing-image regeneration retains its original dimensions unless the user edits them; timeline thumbnails remain square crops, and full preview shows the original image.
- Moment generation, retry, debug, on-demand generation, and regeneration resolve the NovelAI model as `ChatSession.novelAiImageModel` > `CharacterCard.defaultNovelAiImageModel` > global `AppSettings.novelAiImageModel`.
- Legacy moment images load regeneration data from persisted metadata, then PNG metadata, then `imagePrompt` plus decoded image dimensions.
- On-demand image generation for a text-only post reuses `novelAiPromptDesigner.designForMoment(card, post.imageBrief, ...)` then `novelAiImageService.generate(...)`, persists the new path+metadata before replacing/creating, and streams design text + image progress live. Do not change the post text/content.

## UI Rules

- Root tabs when enabled: `聊天 / 朋友圈 / 社区 / 管理`.
- Management settings must keep the global enable switch visible; detailed 朋友圈 settings and debug generation sections show only when global `momentsEnabled` is on.
- Timeline should resemble WeChat/QQ Moments: white background, avatar, nickname, copy, single image, time, like button, like count.
- Timeline top-bar album entry opens `MomentAlbumScreen`: adaptive square tiles include images, text-only posts and failed placeholders; default grouping uses character-card ID, never sender name. Current card names are live; deleted-card groups retain saved sender names. `MomentAlbumPolicy` intersects whitespace-separated keyword terms (text, sender/card name, image Prompt/brief) with local generated-date day/month/year filters, orders newest first, and keeps no-result filters clearable. Album filters live in MomentsViewModel; no post schema changes.
- Album tiles locate the original timeline post by stable post ID against the latest full list, never a filtered/group index. Close the album, scroll the retained LazyListState, highlight the row briefly; a removed target shows a visible notice. Opening a tile never generates an image. Regression fixtures: `MomentAlbumPolicyTest` and `MomentAlbumScreenTest` (synthetic posts/images).
- No comment input, no comment list, no reply-to-chat, no long-term-memory entry.
- Like toggles local state. Public moment display count changes with local like; private moment base remains 0 and may show only local-liked state if product explicitly asks.
- Placeholder failed moments show retry action and stream retry progress; they should not look like successful posts.
- A non-placeholder post whose `imagePath` is blank shows a dark `未生成图片` placeholder (lock icon + 点击查看私密图片) instead of an empty gap; tapping it triggers on-demand generation that streams design text and image progress inline. Old posts with real images are not blanked and still open through the shared preview dialog.
- Bottom 朋友圈 and chat tabs show red dot when unread items exist.
- Deletion stays unobtrusive; tapping the delete icon opens a destructive confirmation dialog.
- Non-placeholder posts expose a header edit action; long-press text opens 编辑朋友圈/复制文字. `MomentPostEditor` prefills original copy and preserves historical sender unless a different sender is explicitly chosen. `MomentPostEditing` lists the owning card and its characters by stable ID, using character avatar before card avatar. ViewModel revalidates the selected sender against the latest card; repository patches latest text/sender snapshot/updatedAt only, retaining card/session ownership, images, likes, visibility, and generation history. Missing-card posts remain text-editable. Save failures retain the editor draft; fullscreen cancel discards its local edit. Fixtures: `MomentPostEditingTest`, `MomentRepositoryTest`, `MomentPostEditorTest`.
- Moment image interactions should reuse shared chat image preview module where possible: open large image, zoom, save/share, set as card avatar/background.

## Persistence

- JSON-file persistence goes through repository/storage patterns already in project.
- Keep entity migrations backward compatible for existing moment JSON.
- Deleting a moment should remove repository record and clean owned image files when safe.
- Deleting a character retains all historical posts, saved sender identity, images, likes, and completed task history. `MomentMediaRetention` protects every post's `senderAvatar`/`imagePath` (including canonical file URI aliases), shared by `DeletionCoordinator` and `CharacterEditViewModel.cleanupAfterCharacterSave`; replacing a card avatar must retain historical files. Deletion removes only pending generation tasks. Missing-card posts remain visible; card-dependent generation still requires an existing card. Regression: MomentMediaRetentionTest.
- Whole-app migration includes Moments and body-image choices; selected posts/tasks migrate even when Moments is disabled. Body images off projects imagePath/generatedImageMetadata to null in the export only; preserve senderAvatar, text/likes/times, imagePrompt/imageBrief, checkpoints and tasks. Scoped replacement preserves omitted local body images/imagePrompt/metadata/versions together on the same post and local-only posts owning omitted media; new posts cannot borrow another post's image. Unselected Moments roots and startup confirmation remain local. Referenced body files remain mandatory when included; omitted refs are excluded from validation/copy/estimate. An already absent historical senderAvatar keeps its missing association and shows a backup/restore warning; current-card originals remain mandatory. See chatbar-app-backup.
- Moment image regeneration appends portable imageVersions through MomentRepository.appendImageVersion under its writer mutex, preserving post identity/content/likes/time and every old image. MomentImageVersions lifts the legacy current path and selects matching Prompt/metadata; previous/next controls never generate. Backups/omission and MomentMediaRetention include retained candidates.
- Multi-image pagination exposes 删除当前图 with separate confirmation. MomentRepository.deleteImageVersion rechecks the selected version under the writer mutex; MomentImageVersions.removeCurrent preserves at least one image, choosing next then previous with matching Prompt/metadata without lifting the removed path. After persistence, MomentsViewModel uses the registered-media scan before deleting an unreferenced generated Moments file. Regressions: MomentRepositoryTest and MomentPostRowLayoutTest.
- Do not delete user-owned unrelated images.

## Verification

- From `app/`, run `.\gradlew.bat :app:compileDebugKotlin` for Kotlin changes.
- Run `.\gradlew.bat test` for policy, prompt assembly, repository, scheduler, or parsing changes.
- Run `powershell -ExecutionPolicy Bypass -File .\ci.ps1 -SkipAssemble` for UI, navigation, background alarm, Android API, or shared behavior changes.
- Add/update JVM tests around `PromptTemplates`, `MomentPolicy`, scheduler limits, repository likes/delete, and debug input assembly when touched.

- Scheduled/debug/on-demand/regenerated images apply optional card defaultImageGenerationSettings after resolving the session/card/global model, preserving size and seed policy. Offline repetition/checkpoint regression: MomentGenerationRegressionTest.

- MomentPostRow keeps image-version controls on a separate row; time/privacy metadata and end-aligned regeneration/delete/like actions also have independent rows. MomentPostRowLayoutTest measures the actual private multi-image post at 320dp and 360dp/1.3 font scale and clicks every image/footer action.

- MomentImageVersions.imagePathOrNull/currentImagePath define null, empty and whitespace-only paths as no image across timeline display, retained candidates, on-demand admission and append CAS. Nonblank paths remain byte-for-byte exact; never trim/canonicalize real paths for concurrent-write checks. MomentImageCommitRuntimeTest commits synthetic already-generated PNG bytes through the real repository and cold storage, including late-result rejection after a real image appears.
