---
name: chatbar-player-config
description: Maintain player display avatars, card-person appearance references, player image profile inheritance, and chat image identity injection.
---

# Player configuration

- `PlayerConfiguration.kt` owns card-scoped `PlayerCharacterReference`, `PlayerAvatar`, and `PlayerImageProfile`. Null session fields inherit the corresponding global field; a disabled image profile explicitly suspends inheritance. The ordinary player name/persona remain separate.
- `PlayerConfigurationPolicy` resolves display avatars independently of image identity. References require the current card ID and a unique person ID; never bind by names or list positions.
- `PlayerConfigurationFields` shares GlobalSettingsScreen and SessionSettingsContent draft UI. Their existing Save/Discard and optimistic draft merge remain authoritative. Uploaded avatars use owned `images/` files; clearing a reference never eagerly deletes an existing image.
- `PlayerAvatarDraftResources` lives at the settings host, not the current category. It owns only exclusively created new files, invalidates in-flight imports on discard, and pins the selected image while saving. Mark a session image committed immediately after durable storage, before cache refresh. Discard/disposal must collect uncommitted imports while preserving old images and successfully committed resources; failed saves keep a live draft retryable. Respect LocalDataMaintenance during cleanup.
- `PlayerImageIdentityPolicy.resolve` snapshots direct positive/negative text and an optional card person. Direct positive overrides the person's `imagePrompt`; a card person has no independent negative field. Invalid references never switch to another person. If no player is visible, unavailable appearance must not force a player or inject text.
- ChatViewModel resolves the effective profile only for new design, then passes it to NovelAiPromptDesigner. The new `PromptTemplates.playerImageIdentitySystem` requests `playerInScene` and per-character `sourceId`. Model output cannot set the transient fixed negative field. After postprocessing, the policy validates IDs, uniqueness, player presence and capacity, and injects fixed appearance only into the player's caption before conversion/serialization.
- JSON repair receives the same identity protocol as initial design; a syntactically repaired response must not lose the source contract. A valid JSON response with an invalid identity contract still fails before the image API.
- `NovelAiImageService.buildRequestBody` is the wire authority: assert matching positive/negative character indices in V4/V5 payloads. V5 Medium still uses its mandatory negative protocol. No-player images must not gain a player or player words.
- Existing-Prompt retry/regeneration retains saved captions; it must not read a new profile or infer old identities from names. New designs use the current snapshot.
- SaveSlot carries both session overrides. SaveSlotPackageStorage includes uploaded avatar media with existing image policy/materialization and validates its reference separately. Keep v8 `imageCount` as the legacy message/background count so readers ignoring new settings do not reject the archive. SessionCopyService and both restore paths preserve configuration. Whole-app backup uses registered nested `imagePath`, `characterCardId`, and `characterId` fields.
- Player-only imports retain a reference's original card/person pair when that card is absent from the imported records; they must neither invent a copied ID nor export an unselected card. Included cards still use ordinary typed remapping.
- Focused tests: PlayerConfigurationPolicyTest, PlayerImageRequestTest, and BackupMergeEngineTest.playerConfigurationReferencesAndAvatarBytesSurviveActualBackupAndCopyRemapping.
