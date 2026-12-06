package com.example.chatbar.domain.backup

import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.image.*
import java.io.File
import java.io.StringWriter
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupExportSelectionTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun write(root: File, path: String, value: String) = File(root, path).also { it.parentFile!!.mkdirs(); it.writeText(value) }
    private fun media(root: File, path: String, bytes: Int) = File(root, path).also {
        it.parentFile!!.mkdirs(); it.writeBytes(ByteArray(bytes) { index -> (index % 251).toByte() })
    }
    private fun engine() = BackupArchive({}, { _, _, _ -> }, { File(it).inputStream() })
    private fun fixture(): File {
        val root = temporary.newFolder()
        for (id in listOf("a", "b")) {
            write(root, "entities/character_cards/$id.json", backupJson.encodeToString(CharacterCard(id = id, name = id, createdAt = 1, updatedAt = 2)))
            write(root, "entities/chat_sessions/$id.json", backupJson.encodeToString(ChatSession(id = id, characterCardId = id, title = id, createdAt = 3, updatedAt = 4)))
        }
        return root
    }
    private fun roundTrip(root: File, selection: AppBackupSelection, password: CharArray? = null): Pair<File, AppBackupSummary> {
        val catalog = BackupExportCatalog.read(root) {}
        val archive = temporary.newFile()
        val summary = archive.outputStream().use {
            engine().create(root, temporary.newFolder(), it, password, 10, "fixture", BackupPreferences(), catalog.plan(selection))
        }
        val work = temporary.newFolder()
        val restored = archive.inputStream().use { engine().extract(it, password, work, temporary.newFolder(), 10) }
        assertEquals(summary, restored)
        assertEquals(2, restored.formatVersion)
        restored.requireCompatibleWith(10)
        return File(work, "files") to restored
    }

    @Test fun backupOmitsMissingInactiveAvatarButRetainsItsSettingsAndOtherAvatar(): Unit {
        val root = fixture()
        val reference = PlayerCharacterReference("a", "person")
        val missing = File(root, "images/missing.png")
        val retained = media(root, "images/retained-avatar.png", 16)
        val global = PlayerSetting(playerAvatar = PlayerAvatar(PlayerAvatarSource.CHARACTER, missing.absolutePath, reference))
        val sessionPath = "entities/chat_sessions/a.json"
        val session = backupJson.decodeFromString<ChatSession>(File(root, sessionPath).readText()).copy(
            playerAvatar = PlayerAvatar(PlayerAvatarSource.NONE, retained.absolutePath)
        )
        val globalPath = "entities/player_setting.json"
        write(root, globalPath, backupJson.encodeToString(global))
        write(root, sessionPath, backupJson.encodeToString(session))
        val selection = AppBackupSelection(globalOptions = setOf("player"), characterIds = setOf("a"),
            sessions = mapOf("a" to BackupSessionChoice()))
        assertEquals(1, BackupExportCatalog.read(root) {}.plan(selection).omittedInactiveAvatarCount)
        val (staged, _) = roundTrip(root, selection)
        val restored = backupJson.decodeFromString<PlayerSetting>(File(staged, globalPath).readText())
        assertEquals(PlayerAvatar(PlayerAvatarSource.CHARACTER, character = reference), restored.playerAvatar)
        assertArrayEquals(retained.readBytes(), File(staged, "images/retained-avatar.png").readBytes())
        assertEquals(global, backupJson.decodeFromString<PlayerSetting>(File(root, globalPath).readText()))

        write(root, globalPath, backupJson.encodeToString(global.copy(
            playerAvatar = global.playerAvatar!!.copy(source = PlayerAvatarSource.IMAGE)
        )))
        assertEquals(0, BackupExportCatalog.read(root) {}.plan(selection).omittedInactiveAvatarCount)
        assertThrows(IllegalStateException::class.java) { roundTrip(root, selection) }
    }

    @Test fun storyOutlineSurvivesSelectedSettingsAndSessionRoundTrip() {
        val root = fixture()
        val draft = StoryOutlineState("剧情大纲", 9, "reply", 2, stale = true, isUserEdited = true)
        val sessionFile = File(root, "entities/chat_sessions/a.json")
        val session = backupJson.decodeFromString<ChatSession>(sessionFile.readText()).copy(
            storyOutlineEnabled = false, storyOutline = draft
        )
        sessionFile.writeText(backupJson.encodeToString(session))
        write(root, "entities/app_settings/singleton.json", backupJson.encodeToString(AppSettings(storyOutlineEnabled = false)))
        val selection = BackupExportCatalog.read(root) {}.allSelection().copy(globalOptions = setOf("storyOutlineEnabled"))
        val (staged, _) = roundTrip(root, selection)
        val settingsFile = File(staged, "entities/app_settings").listFiles()!!.single()
        assertFalse(backupJson.decodeFromString<AppSettings>(settingsFile.readText()).storyOutlineEnabled)
        val restored = backupJson.decodeFromString<ChatSession>(File(staged, "entities/chat_sessions/a.json").readText())
        assertFalse(restored.storyOutlineEnabled)
        assertEquals(draft, restored.storyOutline)
    }

    @Test fun sessionsRequireTheirCardAndCardRemovalClearsDependentChoices() {
        val catalog = BackupExportCatalog.read(fixture()) {}
        val choice = catalog.allSelection().withCharacter("a", false, catalog)
        assertFalse("a" in choice.characterIds)
        assertFalse("a" in choice.sessions)
        assertTrue("b" in choice.sessions)
        assertThrows(IllegalArgumentException::class.java) { catalog.plan(choice.copy(sessions = choice.sessions + ("a" to BackupSessionChoice()))) }
    }

    @Test fun selectedSessionCarriesItsVisionModelAndOnlyItsNamedAccountsInAnEncryptedArchive() {
        val root = fixture()
        val text = ModelConfig("text", "Text", "https://text.example/v1", "", "pro", createdAt = 1,
            visionModelId = "vision", llmAccountId = "text-account")
        val vision = ModelConfig("vision", "Vision", "https://vision.example/v1", "", "flash", createdAt = 1,
            isMultimodal = true, selectableForChat = false, llmAccountId = "vision-account", requiresExplicitApiKey = true)
        val unrelated = text.copy(id = "other", llmAccountId = "other-account")
        val vectors = EmbeddingConfig("default", "Vectors", "https://vectors.example/v1", "", "vectors",
            llmAccountId = "vector-account", legacyLlmKeyMigrationComplete = true)
        for (model in listOf(text, vision, unrelated)) {
            write(root, "entities/model_configs/${model.id}.json", backupJson.encodeToString(model))
        }
        write(root, "entities/embedding_model_config/default.json", backupJson.encodeToString(vectors))
        val session = File(root, "entities/chat_sessions/a.json")
        val original = backupJson.decodeFromString<ChatSession>(session.readText())
        session.writeText(backupJson.encodeToString(original.copy(modelId = text.id)))
        val selection = AppBackupSelection(characterIds = setOf("a"), sessions = mapOf("a" to BackupSessionChoice()))
        val plan = BackupExportCatalog.read(root) {}.plan(selection)
        assertEquals(setOf("text-account", "vision-account", "vector-account"), plan.llmAccountIds)
        val local = listOf(text, vision, unrelated).map {
            LlmApiConnection(LlmApiAccount(it.llmAccountId!!, it.displayName, it.baseUrl), "synthetic-${it.id}")
        } + LlmApiConnection(LlmApiAccount(vectors.llmAccountId!!, vectors.displayName, vectors.baseUrl), "synthetic-vectors")
        val preferences = BackupPreferences(llmApiAccounts = selectBackupLlmApiAccounts(local, plan.llmAccountIds))
        val archive = temporary.newFile()
        assertThrows(IllegalArgumentException::class.java) {
            archive.outputStream().use { engine().create(root, temporary.newFolder(), it, null, 10, "fixture", preferences, plan) }
        }
        val password = "fixture-password".toCharArray()
        archive.outputStream().use { engine().create(root, temporary.newFolder(), it, password, 10, "fixture", preferences, plan) }
        val work = temporary.newFolder()
        archive.inputStream().use { engine().extract(it, password, work, temporary.newFolder(), 10) }
        val restoredModels = File(work, "files/entities/model_configs").listFiles()!!.map {
            backupJson.decodeFromString<ModelConfig>(it.readText())
        }.associateBy(ModelConfig::id)
        assertEquals(mapOf(text.id to text, vision.id to vision), restoredModels)
        val restored = backupJson.decodeFromString<BackupPreferences>(File(work, "preferences.json").readText())
        val restoredVault = mergeBackupLlmApiAccounts(emptyList(), restored.llmApiAccounts).associateBy { it.account.id }
        assertEquals(text.baseUrl, restoredVault.getValue(text.llmAccountId!!).account.baseUrl)
        assertEquals("synthetic-vision", restoredVault.getValue(vision.llmAccountId!!).apiKey)
        assertEquals("synthetic-vectors", restoredVault.getValue(vectors.llmAccountId!!).apiKey)
        assertEquals(vectors, backupJson.decodeFromString<EmbeddingConfig>(
            File(work, "files/entities/embedding_model_config/default.json").readText()
        ))
        assertFalse("other-account" in restoredVault)
        val rotated = LlmApiConnection(restoredVault.getValue(vision.llmAccountId!!).account, "new-local-key")
        val merged = mergeBackupLlmApiAccounts(listOf(rotated), restored.llmApiAccounts)
        assertEquals("new-local-key", merged.single { it.account.id == vision.llmAccountId }.apiKey)
    }

    @Test fun globalImageChoiceCoversHiddenAndFutureSessionsWithoutChangingVoiceArchivesOrSelection() {
        val catalog = BackupExportCatalog.read(fixture()) {}
        val original = catalog.allSelection().copy(sessions = mapOf(
            "a" to BackupSessionChoice(images = true, voice = false, archives = true),
            "b" to BackupSessionChoice(images = false, voice = true, archives = false)
        ))
        val disabled = original.withAllSessionImages(false)
        assertEquals(original.characterIds, disabled.characterIds)
        assertEquals(original.sessions.keys, disabled.sessions.keys)
        original.sessions.forEach { (id, choice) -> assertEquals(choice.copy(images = false), disabled.sessions[id]) }
        val reselected = disabled.withCharacter("b", false, catalog).withCharacter("b", true, catalog)
            .withSessions(listOf("b"), true)
        assertFalse(reselected.sessions.getValue("b").images)
        assertFalse(reselected.withSessions(listOf("a"), false).withAllSessions(catalog).sessions.getValue("a").images)
        val allEnabled = disabled.withAllSessionImages(true)
        original.sessions.forEach { (id, choice) -> assertEquals(choice.copy(images = true), allEnabled.sessions[id]) }
        assertTrue(allEnabled.newSessionChoice().images)
        assertFalse(AppBackupSelection().withAllSessionImages(false).withAllSessions(catalog).sessions.getValue("a").images)
        assertFalse(catalog.lightSelection().newSessionChoice().images)
    }

    @Test fun sessionOnlyBackupBindsInheritedSiliconFlowAccountAtTheOriginalVisionEndpoint() {
        val root = fixture()
        val source = LlmApiAccount("default-account", "Default", "https://api.siliconflow.cn/v1")
        val endpoint = "https://api.siliconflow.com/v1"
        val owner = ModelConfig("text", "Text", "https://text.example/v1", "", "text", createdAt = 1, visionModelId = "vision")
        val vision = ModelConfig("vision", "Vision", endpoint, "", "vision", createdAt = 1, isMultimodal = true)
        write(root, "entities/app_settings.json", backupJson.encodeToString(AppSettings(defaultModelId = owner.id,
            siliconFlowLlmAccountId = source.id)))
        for (model in listOf(owner, vision)) {
            write(root, "entities/model_configs/${model.id}.json", backupJson.encodeToString(model))
        }
        val selection = AppBackupSelection(characterIds = setOf("a"), sessions = mapOf("a" to BackupSessionChoice()))
        val plan = BackupExportCatalog.read(root) {}.plan(selection)
        assertEquals(setOf(source.id), plan.llmAccountIds)

        val (plain, _) = roundTrip(root, selection)
        assertNull(backupJson.decodeFromString<ModelConfig>(File(plain, "entities/model_configs/vision.json").readText()).llmAccountId)

        val archive = temporary.newFile()
        val password = "fixture-password".toCharArray()
        val preferences = BackupPreferences(llmApiAccounts = listOf(BackupLlmApiAccount(source, "fixture-key")))
        archive.outputStream().use { engine().create(root, temporary.newFolder(), it, password, 10, "fixture", preferences, plan) }
        val work = temporary.newFolder()
        archive.inputStream().use { engine().extract(it, password, work, temporary.newFolder(), 10) }
        val models = File(work, "files/entities/model_configs")
        val stagedVision = backupJson.decodeFromString<ModelConfig>(File(models, "vision.json").readText())
        val stagedPreferences = backupJson.decodeFromString<BackupPreferences>(File(work, "preferences.json").readText())
        val portable = stagedPreferences.llmApiAccounts.single()
        assertEquals(portable.account.id, stagedVision.llmAccountId)
        assertEquals(endpoint, portable.account.baseUrl)
        assertEquals("fixture-key", portable.apiKey)
        assertEquals(owner, backupJson.decodeFromString<ModelConfig>(File(models, "text.json").readText()))
        assertNull(backupJson.decodeFromString<AppSettings>(File(work, "files/entities/app_settings.json").readText()).siliconFlowLlmAccountId)
        assertNull(backupJson.decodeFromString<ModelConfig>(File(root, "entities/model_configs/vision.json").readText()).llmAccountId)

        write(root, "entities/model_configs/vision.json", backupJson.encodeToString(vision.copy(requiresExplicitApiKey = true)))
        assertTrue(BackupExportCatalog.read(root) {}.plan(selection).llmAccountIds.isEmpty())

        write(root, "entities/model_configs/vision.json", backupJson.encodeToString(vision))
        write(root, "entities/model_configs/text.json", backupJson.encodeToString(
            owner.copy(baseUrl = endpoint, llmAccountId = portable.account.id)
        ))
        val colliding = BackupLlmApiAccount(portable.account, "independently-rotated-key")
        val (accounts, bindings) = BackupExportCatalog.read(root) {}.plan(selection)
            .projectInheritedAccounts(preferences.llmApiAccounts + colliding)
        val inheritedId = backupJson.decodeFromString<String>(bindings.getValue("entities/model_configs/vision.json"))
        assertNotEquals(portable.account.id, inheritedId)
        assertEquals("fixture-key", accounts.single { it.account.id == inheritedId }.apiKey)
        assertEquals("independently-rotated-key", accounts.single { it.account.id == portable.account.id }.apiKey)
    }

    @Test fun voiceAndArchiveBulkChoicesCoverAllSelectedAndFutureSessionsIndependently() {
        val catalog = BackupExportCatalog.read(fixture()) {}
        var selection = catalog.allSelection()
        selection = selection.withAllSessionContent(BackupSessionContent.VOICE, false)
        assertTrue(selection.sessions.values.all { !it.voice && it.images && it.archives })
        selection = selection.withAllSessionContent(BackupSessionContent.ARCHIVES, false)
        assertTrue(selection.sessions.values.all { !it.voice && !it.archives && it.images })
        selection = selection.withSessions(listOf("b"), false).withSessions(listOf("b"), true)
        assertFalse(selection.sessions.getValue("b").voice)
        assertFalse(selection.sessions.getValue("b").archives)
        selection = selection.withAllSessionContent(BackupSessionContent.VOICE, true)
        assertTrue(selection.sessions.values.all { it.voice && !it.archives && it.images })
        selection = selection.withAllSessionContent(BackupSessionContent.ARCHIVES, true)
        assertTrue(selection.sessions.values.all { it.voice && it.archives && it.images })
        assertEquals(BackupSessionChoice(false, false, false), catalog.lightSelection().newSessionChoice())
    }

    @Test fun momentImageChoiceOmitsBodyMediaOnlyAndKeepsHistoricalIdentityAndProgress() {
        val root = fixture()
        val avatar = media(root, "images/moment-avatar.png", 4096)
        val picture = media(root, "images/moment-body.png", 128 * 1024)
        val post = MomentPost(id = "post", characterCardId = "deleted-card", sessionId = "old-session",
            senderCharacterId = "old-speaker", senderName = "历史角色", senderAvatar = avatar.path,
            text = "正文保留 ${picture.path}", imagePath = picture.path, imagePrompt = "可重新生图的提示词", imageBrief = "配图意图",
            generatedImageMetadata = GeneratedImageMetadata(picture.path, "prompt", negativePrompt = "negative", sizePreset = "fixture", width = 10, height = 20),
            userLiked = true, baseLikeCount = 23, generationCheckpoint = "{\"draft\":{\"text\":\"断点\"}}",
            scheduledAt = 10, generatedAt = 20, createdAt = 30, updatedAt = 40)
        val source = write(root, "entities/moment_posts/post.json", backupJson.encodeToString(post))
        val before = source.readText()
        val task = MomentTask(id = "task", characterCardId = "deleted-card", sessionId = "old-session", scheduledAt = 10,
            status = MomentTaskStatus.COMPLETED, postId = post.id, createdAt = 1, updatedAt = 20)
        write(root, "entities/moment_tasks/task.json", backupJson.encodeToString(task))
        val without = AppBackupSelection(moments = true, momentsImages = false)
        val (staged, summary) = roundTrip(root, without)
        val restored = backupJson.decodeFromString<MomentPost>(File(staged, "entities/moment_posts/post.json").readText())
        assertEquals(post.copy(senderAvatar = restored.senderAvatar, imagePath = null, generatedImageMetadata = null), restored)
        assertArrayEquals(avatar.readBytes(), File(staged, "images/moment-avatar.png").readBytes())
        assertFalse(File(staged, "images/moment-body.png").exists())
        assertEquals(task, backupJson.decodeFromString<MomentTask>(File(staged, "entities/moment_tasks/task.json").readText()))
        assertFalse(summary.scope!!.momentsImages)
        assertEquals(before, source.readText())
        val catalog = BackupExportCatalog.read(root) {}
        val with = without.copy(momentsImages = true)
        assertTrue(catalog.estimate(with).bytes - catalog.estimate(without).bytes >= picture.length())
        val (full, _) = roundTrip(root, with)
        assertArrayEquals(picture.readBytes(), File(full, "images/moment-body.png").readBytes())
        val restoredFull = backupJson.decodeFromString<MomentPost>(File(full, "entities/moment_posts/post.json").readText())
        assertNotNull(restoredFull.generatedImageMetadata)
        assertNotNull(restoredFull.imagePath)
    }

    @Test fun retainedImageVersionsAndReplyRedoSurviveBackupAndOptionalBodyOmission() {
        val root = temporary.newFolder()
        val cardId = "version-review-card"
        val sessionId = "version-review-session"
        write(root, "entities/app_settings.json", backupJson.encodeToString(AppSettings(momentsEnabled = true)))
        write(root, "entities/character_cards/$cardId.json", backupJson.encodeToString(CharacterCard(
            id = cardId, name = "备选保留合成测试卡", createdAt = 1, updatedAt = 1)))
        write(root, "entities/chat_sessions/$sessionId.json", backupJson.encodeToString(ChatSession(
            id = sessionId, characterCardId = cardId, title = "备选保留离线验收", createdAt = 1, updatedAt = 1)))
        var reply = ChatMessage("version-review-reply", sessionId, MessageRole.ASSISTANT, "合成备选第1条", createdAt = 2, updatedAt = 2)
        repeat(25) { i -> reply = com.example.chatbar.domain.chat.MessageAlternativeVersionPolicy.append(reply,
            "合成备选第${i + 2}条：删除此版本不应影响其他版本。", "review-version-$i") }
        write(root, "entities/chat_messages/${sessionId}_${reply.id}.json", backupJson.encodeToString(reply))
        val original = ChatMessage("version-review-repair", sessionId, MessageRole.ASSISTANT, "修复前的合成文本", createdAt = 3, updatedAt = 3)
        val repaired = com.example.chatbar.domain.chat.MessageFormatRepairPolicy.replaceCurrentDisplayContent(original,
            "修复后的合成文本（已保存，不需要AI重做）", com.example.chatbar.domain.chat.MessageFormatRepairPolicy.completedRepairNotice(
                original.content, "修复后的合成文本（已保存，不需要AI重做）"))
        write(root, "entities/chat_messages/${sessionId}_${repaired.id}.json", backupJson.encodeToString(repaired))
        val oldImage = File(root, "images/review-red.png").also { it.parentFile.mkdirs() }
        val newImage = File(root, "images/review-green.png")
        fun png(file: File, color: Int) {
            val image = java.awt.image.BufferedImage(32, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            for (x in 0..31) for (y in 0..31) image.setRGB(x, y, color)
            check(javax.imageio.ImageIO.write(image, "png", file))
        }
        png(oldImage, 0xffff0000.toInt()); png(newImage, 0xff00ff00.toInt())
        val post = MomentPost("version-review-moment", cardId, sessionId, senderName = "合成测试角色",
            text = "两张合成备选图：红色第一张、绿色第二张。切换不调用AI。", imagePath = oldImage.path,
            imagePrompt = "red fixture", scheduledAt = 1, generatedAt = 2)
        val retained = com.example.chatbar.domain.moment.MomentImageVersions.append(post, newImage.path, "green fixture", null)
        write(root, "entities/moment_posts/${post.id}.json", backupJson.encodeToString(retained))
        val catalog = BackupExportCatalog.read(root) {}
        val (full, _) = roundTrip(root, catalog.allSelection())
        val restored = backupJson.decodeFromString<MomentPost>(File(full, "entities/moment_posts/${post.id}.json").readText())
        assertEquals(2, restored.imageVersions.size)
        assertArrayEquals(oldImage.readBytes(), File(full, "images/review-red.png").readBytes())
        assertArrayEquals(newImage.readBytes(), File(full, "images/review-green.png").readBytes())
        val reopenedReply = backupJson.decodeFromString<ChatMessage>(File(full, "entities/chat_messages/${sessionId}_${reply.id}.json").readText())
        assertEquals(26, reopenedReply.alternatives.size)
        val reopenedRepair = backupJson.decodeFromString<ChatMessage>(File(full, "entities/chat_messages/${sessionId}_${repaired.id}.json").readText())
        assertNotNull(com.example.chatbar.domain.chat.MessageFormatRepairPolicy.redoRepair(
            requireNotNull(com.example.chatbar.domain.chat.MessageFormatRepairPolicy.restoreOriginal(reopenedRepair))))
        val (without, _) = roundTrip(root, catalog.allSelection().copy(momentsImages = false))
        val omitted = backupJson.decodeFromString<MomentPost>(File(without, "entities/moment_posts/${post.id}.json").readText())
        assertNull(omitted.imagePath); assertTrue(omitted.imageVersions.isEmpty())
        assertFalse(File(without, "images/review-red.png").exists()); assertFalse(File(without, "images/review-green.png").exists())
        // CI may retain this entirely synthetic fixture for human acceptance; ordinary test runs stay temporary.
        System.getenv("VERSION_REVIEW_FIXTURE_DIR")?.let { destination ->
            val out = File(destination).also { it.mkdirs() }
            File(out, "reply-media-synthetic.cbbackup").outputStream().use {
                engine().create(root, temporary.newFolder(), it, null, 10, "synthetic-version-review", BackupPreferences(), catalog.plan(catalog.allSelection()))
            }
        }
    }

    @Test fun earlierScopeWithoutMomentImageFlagDefaultsToIncluded() {
        val oldScope = "{\"globalOptions\":[],\"characters\":0,\"sessions\":0,\"sessionsWithImages\":0,\"sessionsWithVoice\":0,\"sessionsWithArchives\":0,\"studioSettings\":false,\"studioHistory\":false,\"studioHistoryImages\":true,\"moments\":true}"
        assertTrue(backupJson.decodeFromString<AppBackupExportScope>(oldScope).momentsImages)
    }

    @Test fun imageChoicesRemoveOnlyProjectedAttachmentsAndRetainSharedOriginalOnce() {
        val root = fixture()
        val shared = media(root, "images/shared.png", 128 * 1024)
        val unused = media(root, "images/unreferenced.png", 512 * 1024)
        for (id in listOf("a", "b")) write(root, "entities/chat_messages/$id.json", backupJson.encodeToString(ChatMessage(
            id = id, sessionId = id, role = MessageRole.USER, content = "正文路径不替换 ${shared.path}",
            images = listOf(shared.path), alternatives = listOf("版本一", "版本二"), currentAlternativeIndex = 1,
            generatedImageMetadata = listOf(GeneratedImageMetadata(shared.path, "prompt", negativePrompt = "negative", sizePreset = "fixture", width = 10, height = 20)),
            createdAt = 5, updatedAt = 6, sourceTurnId = "turn-$id", sourceTurnOrder = 7
        )))
        val before = File(root, "entities/chat_messages/a.json").readText()
        val catalog = BackupExportCatalog.read(root) {}
        val chosen = catalog.allSelection().copy(sessions = mapOf("a" to BackupSessionChoice(images = false), "b" to BackupSessionChoice()))
        val (staged, summary) = roundTrip(root, chosen, "fixture-password".toCharArray())
        val a = backupJson.decodeFromString<ChatMessage>(File(staged, "entities/chat_messages/a.json").readText())
        val b = backupJson.decodeFromString<ChatMessage>(File(staged, "entities/chat_messages/b.json").readText())
        assertEquals(emptyList<String>(), a.images)
        assertTrue(a.generatedImageMetadata.isEmpty())
        assertEquals(listOf("版本一", "版本二"), a.alternatives)
        assertEquals(1, a.currentAlternativeIndex)
        assertEquals("turn-a", a.sourceTurnId)
        assertEquals(7L, a.sourceTurnOrder)
        assertTrue(a.content.contains(shared.path))
        assertEquals(1, b.images.size)
        assertArrayEquals(shared.readBytes(), File(staged, "images/shared.png").readBytes())
        assertFalse(File(staged, "images/unreferenced.png").exists())
        assertTrue(unused.isFile)
        assertEquals(before, File(root, "entities/chat_messages/a.json").readText())
        assertEquals(1, summary.scope!!.sessionsWithImages)
        val noImages = chosen.copy(sessions = chosen.sessions.mapValues { it.value.copy(images = false) })
        assertTrue(catalog.estimate(chosen).bytes - catalog.estimate(noImages).bytes >= shared.length())
    }

    @Test fun metadataOnlyStudioPreservesRecipesDistinctImageIdentitiesAndSeeds() {
        val root = fixture()
        val first = media(root, "images/generated/history/first.png", 4096)
        val second = media(root, "images/generated/history/second.png", 4096)
        val history = NovelAiGenerationHistoryEntry(id = "history", images = listOf(
            NovelAiGenerationHistoryImage(first.path, 42), NovelAiGenerationHistoryImage(second.path, 43)
        ), recipe = NovelAiGenerationRecipe(stylePrompt = "画风", basePrompt = "正文", negativePrompt = "negative",
            settings = NovelAiGenerationSettings(seedMode = NovelAiSeedMode.FIXED, seed = 42, steps = 36, count = 2)), createdAt = 100)
        write(root, "entities/novelai_generation_history/history.json", backupJson.encodeToString(history))
        val (staged, summary) = roundTrip(root, AppBackupSelection(studioHistory = true, studioHistoryImages = false))
        val restored = backupJson.decodeFromString<NovelAiGenerationHistoryEntry>(File(staged, "entities/novelai_generation_history/history.json").readText())
        assertEquals(history.recipe, restored.recipe)
        assertEquals(history.createdAt, restored.createdAt)
        assertEquals(listOf(42L, 43L), restored.images.map { it.seed })
        assertTrue(restored.images.all { it.originalOmitted })
        assertEquals(2, restored.images.map { it.path }.distinct().size)
        assertFalse(File(staged, "images").exists())
        assertFalse(summary.scope!!.studioHistoryImages)
        val remaining = NovelAiHistoryDeletionPolicy.apply(listOf(restored), listOf(NovelAiHistoryImageSelection("history", restored.images.first().path)))
        assertEquals(listOf(restored.images.last()), remaining["history"]!!.images)
    }

    @Test fun voiceAndArchivesAreIndependentAndProgressTravelsWithSession() {
        val root = fixture()
        val audio = media(root, "audio/generated/voice.mp3", 8192)
        val voice = GeneratedVoiceMessage.create(sessionId = "a", messageId = "message", anchorId = "anchor", sourceOrder = 1,
            sourceSegmentKind = "dialogue", sourceSpeakerName = "角色", sourceText = "正文", taggedText = "正文",
            characterId = "speaker", characterName = "角色", voice = FishAudioVoiceBinding("reference", "voice"),
            fishModelId = "fixture", audioPath = audio.path, durationMs = 100, byteLength = audio.length())
        write(root, "entities/generated_voice_messages/voice.json", backupJson.encodeToString(voice))
        write(root, "entities/chat_drafts/a.json", backupJson.encodeToString(ChatDraft("a", "未发送草稿", 80)))
        write(root, "entities/chat_scroll_positions/a.json", backupJson.encodeToString(ChatScrollPosition(sessionId = "a")))
        write(root, "entities/memory_states/a.json", backupJson.encodeToString(MemorySessionState("a")))
        val packageFile = media(root, "save_slot_packages/retained.cbsave", 4096)
        write(root, "entities/save_slots/slot.json", backupJson.encodeToString(SaveSlot(schemaVersion = 8, id = "slot", sessionId = "a",
            name = "snapshot", packageRef = SaveSlotPackageRef(packageFile.name, byteLength = packageFile.length()), createdAt = 90)))
        val selection = AppBackupSelection(characterIds = setOf("a"), sessions = mapOf("a" to BackupSessionChoice(voice = false, archives = true)))
        val (staged, _) = roundTrip(root, selection)
        assertFalse(File(staged, "entities/generated_voice_messages").exists())
        assertFalse(File(staged, "audio").exists())
        assertTrue(File(staged, "entities/chat_drafts/a.json").isFile)
        assertTrue(File(staged, "entities/chat_scroll_positions/a.json").isFile)
        assertTrue(File(staged, "entities/memory_states/a.json").isFile)
        assertArrayEquals(packageFile.readBytes(), File(staged, "save_slot_packages/retained.cbsave").readBytes())
        val (other, _) = roundTrip(root, selection.copy(sessions = mapOf("a" to BackupSessionChoice(voice = true, archives = false))))
        assertArrayEquals(audio.readBytes(), File(other, "audio/generated/voice.mp3").readBytes())
        assertFalse(File(other, "save_slot_packages").exists())
        assertFalse(File(other, "entities/save_slots").exists())
    }

    @Test fun individualGlobalChoicesResetOmittedFieldsWithoutEditingSource() {
        val root = fixture()
        val settings = AppSettings(themeMode = ThemeMode.DARK, chatBubbleFontScale = 1.8f, siliconFlowApiKey = "secret")
        val source = write(root, "entities/app_settings.json", backupJson.encodeToString(settings))
        val before = source.readText()
        val (staged, _) = roundTrip(root, AppBackupSelection(globalOptions = setOf("themeMode")))
        val restored = backupJson.decodeFromString<AppSettings>(File(staged, "entities/app_settings.json").readText())
        assertEquals(ThemeMode.DARK, restored.themeMode)
        assertEquals(AppSettings().chatBubbleFontScale, restored.chatBubbleFontScale)
        assertEquals("", restored.siliconFlowApiKey)
        assertEquals(before, source.readText())
    }

    @Test fun selectedSaveSlotPackageNamesCannotEscapeTheRegisteredDirectory() {
        val root = fixture()
        val selection = AppBackupSelection(characterIds = setOf("a"),
            sessions = mapOf("a" to BackupSessionChoice(archives = true)))
        for (name in listOf("../outside.cbsave", "nested/slot.cbsave", "..", ".", "outside\\slot.cbsave")) {
            write(root, "entities/save_slots/slot.json", backupJson.encodeToString(SaveSlot(
                schemaVersion = 8, id = "slot", sessionId = "a", name = "fixture", createdAt = 1,
                packageRef = SaveSlotPackageRef(name, byteLength = 1))))
            assertThrows(IllegalArgumentException::class.java) { BackupExportCatalog.read(root) {}.plan(selection) }
        }
    }

    @Test fun selectedSessionBindsOmittedDefaultsAndKeepsReferencedArchivedDependencies() {
        val root = fixture()
        write(root, "entities/app_settings.json", backupJson.encodeToString(AppSettings(defaultModelId = "default-model", defaultFormatCardId = "default-format")))
        write(root, "entities/chat_sessions/a.json", "{\"id\":\"a\",\"characterCardId\":\"a\",\"title\":\"a\",\"createdAt\":1,\"updatedAt\":2}")
        write(root, "entities/model_configs/default-model.json", "{\"id\":\"default-model\",\"displayName\":\"fixture\"}")
        write(root, "entities/model_configs/archived-model.json", "{\"id\":\"archived-model\",\"displayName\":\"fixture\"}")
        write(root, "entities/format_cards/default-format.json", "{\"id\":\"default-format\",\"name\":\"fixture\"}")
        write(root, "entities/save_slots/slot.json", backupJson.encodeToString(SaveSlot(id = "slot", sessionId = "a", name = "snapshot", modelId = "archived-model", createdAt = 1)))
        val (staged, _) = roundTrip(root, AppBackupSelection(characterIds = setOf("a"), sessions = mapOf("a" to BackupSessionChoice())))
        val restored = backupJson.decodeFromString<ChatSession>(File(staged, "entities/chat_sessions/a.json").readText())
        assertEquals("default-model", restored.modelId)
        assertEquals("default-format", restored.formatCardId)
        assertTrue(File(staged, "entities/model_configs/archived-model.json").isFile)
        assertTrue(File(staged, "entities/model_configs/default-model.json").isFile)
        assertTrue(File(staged, "entities/format_cards/default-format.json").isFile)
        assertNull(backupJson.decodeFromString<AppSettings>(File(staged, "entities/app_settings.json").readText()).defaultModelId)
    }

    @Test fun registeredRelativeMediaPathsAreCollectedAndMappedAcrossDirectories() {
        val root = fixture()
        val original = media(root, "images/relative.png", 1024)
        write(root, "entities/chat_messages/a.json", backupJson.encodeToString(ChatMessage(id = "a", sessionId = "a", role = MessageRole.USER,
            content = "fixture", images = listOf("images/relative.png"), createdAt = 1, updatedAt = 2)))
        val (staged, _) = roundTrip(root, AppBackupSelection(characterIds = setOf("a"), sessions = mapOf("a" to BackupSessionChoice())))
        val restored = backupJson.decodeFromString<ChatMessage>(File(staged, "entities/chat_messages/a.json").readText())
        assertTrue(File(restored.images.single()).isAbsolute)
        assertArrayEquals(original.readBytes(), File(staged, "images/relative.png").readBytes())
    }

    @Test fun streamingReplacementSkipsMediaCallbacksAndCountsUtf8AcrossSurrogates() {
        val out = StringWriter()
        val mapped = mutableListOf<String>()
        BackupJsonStream("{\"images\":[\"missing.png\"],\"content\":\"正文🙂\",\"id\":\"keep\"}".reader(), out,
            replaceValue = { fields -> "[]".takeIf { fields == listOf("images") } }, extraRootFields = mapOf("modelId" to "\"model\"")
        ) { path, _ -> mapped.add(path); path }.copy()
        assertTrue(mapped.isEmpty())
        assertTrue(out.toString().contains("正文🙂"))
        assertTrue(out.toString().contains("\"modelId\":\"model\""))
        val counter = ByteCountingWriter()
        out.toString().forEach { counter.write(it.code) }
        counter.flush()
        assertEquals(out.toString().toByteArray(Charsets.UTF_8).size.toLong(), counter.bytes)
    }
}
