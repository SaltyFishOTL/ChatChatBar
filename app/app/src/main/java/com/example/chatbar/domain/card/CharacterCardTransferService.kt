package com.example.chatbar.domain.card

import android.util.Base64
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterInfo
import com.example.chatbar.data.local.entity.DocumentInfo
import com.example.chatbar.data.local.entity.RagIndexStatus
import com.example.chatbar.data.local.entity.WorldBook
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.data.repository.FormatCardRepository
import com.example.chatbar.data.repository.WorldBookRepository
import com.example.chatbar.domain.prompt.PromptTemplates
import com.example.chatbar.domain.rag.RagRepository
import java.io.File
import java.util.Base64 as JvmBase64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

class CharacterCardTransferService(
    private val app: ChatBarApp,
    private val repository: CharacterRepository,
    private val worldBookRepository: WorldBookRepository,
    private val formatCardRepository: FormatCardRepository,
    private val ragRepository: RagRepository,
    private val json: Json
) {
    suspend fun exportJson(id: String): String = withContext(Dispatchers.IO) {
        val card = repository.getById(id) ?: error("角色卡不存在")
        json.encodeToString(CharacterCardPackage.serializer(), packageCard(card))
    }

    suspend fun exportPng(
        id: String,
        options: CharacterCardPngExportOptions = CharacterCardPngExportOptions()
    ): ByteArray = withContext(Dispatchers.IO) {
        val card = repository.getById(id) ?: error("角色卡不存在")
        val packageJson = json.encodeToString(CharacterCardPackage.serializer(), packageCard(card))
        val renderedPng = CharacterCardPngRenderer.render(app, card, options)
        val payload = JvmBase64.getEncoder().encodeToString(packageJson.toByteArray(Charsets.UTF_8))
        PngTextChunks.insertTextChunk(renderedPng, PngTextChunks.CHATBAR_CHARACTER_KEYWORD, payload)
    }

    fun decode(rawJson: String): CharacterCardPackage =
        json.decodeFromString(CharacterCardPackage.serializer(), rawJson)
            .withoutEmptyCharacterPlaceholders()
            .also(CharacterCardPackage::validateForImport)

    fun decodePng(pngBytes: ByteArray): CharacterCardPackage? {
        val payload = PngTextChunks.extractTextChunk(pngBytes, PngTextChunks.CHATBAR_CHARACTER_KEYWORD) ?: return null
        val rawJson = if (payload.trimStart().startsWith("{")) {
            payload
        } else {
            String(JvmBase64.getDecoder().decode(payload), Charsets.UTF_8)
        }
        return decode(rawJson)
    }

    suspend fun duplicate(id: String): CharacterCard = withContext(Dispatchers.IO) {
        com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val source = repository.getById(id) ?: error("角色卡不存在")
            val name = NamePolicy.nextCopyName(source.name, repository.getAll().map { it.name })
            val bindings = mutableMapOf<String, WorldBook>()
            val packaged = packageCard(source) { bindings[it.id] = it }
            saveNew(materialize(packaged, UUID.randomUUID().toString(), name,
                localBindings = bindings, copySource = source))
        }
    }

    suspend fun importNew(
        packageData: CharacterCardPackage,
        requestedName: String = packageData.card.name,
        presetKey: String? = null,
        presetVersion: Int? = null
    ): CharacterCard = withContext(Dispatchers.IO) {
        com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val normalizedPackage = packageData.withoutEmptyCharacterPlaceholders()
            normalizedPackage.validateForImport()
            val cards = repository.getAll()
            val uniqueName = if (cards.any { NamePolicy.isSame(it.name, requestedName) }) {
                NamePolicy.nextCopyName(requestedName, cards.map { it.name })
            } else NamePolicy.normalize(requestedName)
            // A prior binding can corroborate a local edit even when the import
            // regenerated book IDs. A display title alone cannot establish it.
            val priorPresetBindings = if (presetKey.isNullOrBlank()) emptyList() else cards.asSequence()
                .filter { it.sourcePresetKey == presetKey && it.sourcePresetVersion == presetVersion }
                .map { WorldBookReusePolicy.presetBindings(it.name, normalizedPackage.card.name, it.worldBookIds.toSet()) }
                .toList()
            saveNew(materialize(
                normalizedPackage, UUID.randomUUID().toString(), uniqueName, presetKey, presetVersion,
                priorPresetBindings = priorPresetBindings
            ))
        }
    }

    suspend fun overwrite(
        existingId: String,
        packageData: CharacterCardPackage,
        presetKey: String? = null,
        presetVersion: Int? = null
    ): CharacterCard = withContext(Dispatchers.IO) {
        com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val normalizedPackage = packageData.withoutEmptyCharacterPlaceholders()
            normalizedPackage.validateForImport()
            val existing = repository.getById(existingId) ?: error("待覆盖角色卡不存在")
            val replacement = materialize(
                packageData = normalizedPackage,
                id = existing.id,
                name = existing.name,
                presetKey = presetKey,
                presetVersion = presetVersion,
                createdAt = existing.createdAt,
                previousBookIds = existing.worldBookIds.toSet()
            )
            try {
                repository.save(replacement)
            } catch (error: Throwable) {
                cleanupFailedSave(replacement, error)
                throw error
            }
            deleteOwnedResources(existing)
            replacement
        }
    }

    suspend fun deleteCard(id: String) = withContext(Dispatchers.IO) {
        app.deletionCoordinator.deleteCharacter(id)
    }

    private suspend fun packageCard(card: CharacterCard, onBound: (WorldBook) -> Unit = {}): CharacterCardPackage {
        val exportableCharacters = card.characters.filterNot(CharacterPlaceholderPolicy::isEmpty)
        require(exportableCharacters.all { it.name.isNotBlank() }) { "人物名称不能为空" }
        val documents = card.customDocuments.map { doc ->
            val file = requireResourceFile(doc.filePath, "参考文档 ${doc.fileName}")
            PackagedDocument(doc.fileName, doc.fileType, file.readText())
        }
        val images = linkedMapOf<String, PackagedImage>()
        val resourceIdsByPath = mutableMapOf<String, String>()
        fun packageImage(path: String?, resourceId: String, label: String): String? {
            path?.takeIf(String::isNotBlank) ?: return null
            resourceIdsByPath[path]?.let { return it }
            val file = requireResourceFile(path, label)
            images[resourceId] = PackagedImage(
                fileName = file.name.ifBlank { "$resourceId.jpg" },
                data = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
            )
            resourceIdsByPath[path] = resourceId
            return resourceId
        }
        val packagedCharacters = exportableCharacters.mapIndexed { index, character ->
            PackagedCharacter(
                name = character.name,
                profile = character.profile,
                unifiedInfo = character.unifiedInfo,
                appearance = character.appearance,
                appearanceImageResourceId = packageImage(
                    character.appearanceImage,
                    "character-$index-appearance",
                    "人物 ${character.name} 的专属头像"
                ),
                clothing = character.clothing,
                abilities = character.abilities,
                habits = character.habits,
                background = character.background,
                relationships = character.relationships,
                speakingStyle = character.speakingStyle,
                imagePrompt = character.imagePrompt,
                fishAudioVoice = character.fishAudioVoice,
                enabled = character.enabled
            )
        }
        return CharacterCardPackage(
            card = PackagedCharacterCard(
                name = card.name,
                botName = card.botName,
                avatarResourceId = packageImage(card.avatar, "avatar", "角色卡头像"),
                characters = packagedCharacters,
                greeting = card.greeting,
                alternateGreetings = card.alternateGreetings,
                chatBackgroundResourceId = packageImage(card.chatBackground, "chat-background", "聊天背景"),
                chatBackgroundImageResourceIds = card.chatBackgroundImages.distinct().mapIndexedNotNull { index, path ->
                    packageImage(path, "chat-background-$index", "聊天背景图 ${index + 1}")
                },
                editMode = card.editMode,
                mergeCharacterInfo = card.mergeCharacterInfo,
                basicSetting = card.basicSetting,
                freeformCharacterText = card.freeformCharacterText,
                defaultImagePrompt = card.defaultImagePrompt,
                defaultImageNegativePrompt = PromptTemplates.effectiveCharacterNaiNegativePrompt(card.defaultImageNegativePrompt),
                defaultNovelAiImageModel = card.defaultNovelAiImageModel,
                defaultImageGenerationSettings = card.defaultImageGenerationSettings,
                systemPrompt = card.systemPrompt,
                postHistoryInstructions = card.postHistoryInstructions,
                mesExample = card.mesExample,
                creatorNotes = card.creatorNotes,
                tags = card.tags,
                creator = card.creator,
                characterVersion = card.characterVersion,
                extensions = card.extensions,
                characterBook = card.characterBook
            ),
            documents = documents,
            images = images,
            defaultFormatCard = card.defaultFormatCardId?.takeIf(String::isNotBlank)?.let { formatId ->
                val format = formatCardRepository.getById(formatId)
                    ?: error("绑定的默认格式卡不存在，请在角色卡编辑页重新选择或取消绑定")
                FormatCardPackage(
                    name = format.name,
                    content = format.content,
                    userTools = format.userTools,
                    sourcePresetKey = format.sourcePresetKey,
                    sourcePresetVersion = format.sourcePresetVersion,
                    actionOptionsFormat = format.actionOptionsFormat
                ).also { it.validateForImport() }
            },
            worldBooks = (
                // Read each binding once. The local witness and the retained
                // package row must be the same object even for legacy repeats.
                card.worldBookIds.distinct().mapNotNull { id ->
                    worldBookRepository.getById(id)?.also { if (it.id == id) onBound(it) }
                } +
                    listOfNotNull(card.characterBook)
                ).distinctBy { it.id }
        )
    }

    private suspend fun materialize(
        packageData: CharacterCardPackage,
        id: String,
        name: String,
        presetKey: String? = null,
        presetVersion: Int? = null,
        createdAt: Long = System.currentTimeMillis(),
        localBindings: Map<String, WorldBook> = emptyMap(),
        copySource: CharacterCard? = null,
        previousBookIds: Set<String> = emptySet(),
        priorPresetBindings: List<WorldBookReusePolicy.Bindings> = emptyList()
    ): CharacterCard {
        val now = System.currentTimeMillis()
        val createdFiles = mutableListOf<File>()
        try {
            val card = packageData.card
            val existingWorldBooks = worldBookRepository.getAll()
            val worldBookNames = existingWorldBooks.map { it.name }.toMutableList()
            // Package equivalence cannot depend on a local rename or copy number.
            val packageTitle = "${card.name} 世界书"
            val fallbackName = "$name 世界书"
            // A legacy inline alias cannot compete with the file that the source
            // card actually binds. Resolve that pair exactly as startup would.
            val boundInline = card.characterBook?.takeIf {
                copySource != null && it.id.isNotBlank() && it.id in localBindings
            }
            val requestedWorldBooks = WorldBookReusePolicy.packagedDependencies(
                packageData.worldBooks, card.characterBook?.takeIf { boundInline == null },
                presetKey, presetVersion, packageTitle, localBindings
            )
            // Generated copy names must not take a later declaration's original name.
            val reservedNames = requestedWorldBooks.map { it.name }.filter { it.isNotBlank() }
            val reusedWorldBooks = WorldBookReusePolicy.reusablePackagedDependencies(
                requestedWorldBooks, existingWorldBooks, localBindings, presetKey, presetVersion,
                fallbackName, previousBookIds, priorPresetBindings
            )
            // Reject unsafe replacements before creating any attachment or book.
            val imagePathMap = materializeImages(packageData.images, now, createdFiles)
            val docsDir = File(app.filesDir, "documents").also(File::mkdirs)
            val documents = packageData.documents.map { packaged ->
                val docId = UUID.randomUUID().toString()
                val safeName = safeFileName(packaged.fileName)
                val file = File(docsDir, "card_${now}_${docId}_$safeName")
                createdFiles += file
                file.writeText(packaged.content)
                DocumentInfo.create(packaged.fileName, file.absolutePath, packaged.fileType).copy(id = docId, addedAt = now)
            }
            val importedWorldBooks = requestedWorldBooks.mapIndexed { index, source ->
                reusedWorldBooks[index] ?: createImportedWorldBook(
                    source = source,
                    cardName = name,
                    presetKey = presetKey,
                    presetVersion = presetVersion,
                    now = now,
                    existingNames = worldBookNames,
                    reservedNames = reservedNames
                ).also {
                    worldBookRepository.save(it)
                    worldBookNames += it.name
                }
            }
            val bindings = importedWorldBooks.map { it.id }.toMutableList()
            if (boundInline != null && copySource != null) {
                val resolved = EmbeddedBookResolver(worldBookRepository).persist(
                    copySource, boundInline, localBindings.getValue(boundInline.id)
                )
                if (resolved !in bindings) bindings += resolved
            }
            return CharacterCard(
                id = id,
                name = NamePolicy.normalize(name),
                botName = card.botName,
                avatar = card.avatarResourceId?.let(imagePathMap::getValue),
                characters = CharacterSpeakerNamePolicy.normalizeUnique(
                    card.characters.map { character ->
                        CharacterInfo(
                            id = UUID.randomUUID().toString(),
                            name = character.name,
                            profile = character.profile,
                            unifiedInfo = character.unifiedInfo,
                            appearance = character.appearance,
                            appearanceImage = character.appearanceImageResourceId?.let(imagePathMap::getValue),
                            clothing = character.clothing,
                            abilities = character.abilities,
                            habits = character.habits,
                            background = character.background,
                            relationships = character.relationships,
                            speakingStyle = character.speakingStyle,
                            imagePrompt = character.imagePrompt,
                            fishAudioVoice = character.fishAudioVoice,
                enabled = character.enabled
                        )
                    }
                ),
                customDocuments = documents,
                greeting = card.greeting,
                alternateGreetings = card.alternateGreetings,
                chatBackground = card.chatBackgroundResourceId?.let(imagePathMap::getValue),
                chatBackgroundImages = card.chatBackgroundImageResourceIds.map(imagePathMap::getValue).distinct(),
                editMode = card.editMode,
                mergeCharacterInfo = card.mergeCharacterInfo,
                basicSetting = card.basicSetting,
                freeformCharacterText = card.freeformCharacterText,
                defaultImagePrompt = card.defaultImagePrompt,
                defaultImageNegativePrompt = PromptTemplates.effectiveCharacterNaiNegativePrompt(card.defaultImageNegativePrompt),
                defaultNovelAiImageModel = card.defaultNovelAiImageModel,
                defaultImageGenerationSettings = card.defaultImageGenerationSettings,
                systemPrompt = card.systemPrompt,
                postHistoryInstructions = card.postHistoryInstructions,
                mesExample = card.mesExample,
                creatorNotes = card.creatorNotes,
                tags = card.tags,
                creator = card.creator,
                characterVersion = card.characterVersion,
                extensions = card.extensions,
                worldBookIds = bindings,
                defaultFormatCardId = packageData.defaultFormatCard?.let {
                    FormatCardTransferService(formatCardRepository, json).importCharacterDefault(it).id
                },
                characterBook = null,
                boundWorldBookId = null,
                sourcePresetKey = presetKey,
                sourcePresetVersion = presetVersion,
                ragIndexStatus = RagIndexStatus.NOT_INDEXED.name,
                ragIndexDone = 0,
                ragIndexTotal = documents.size,
                ragIndexMessage = if (documents.isEmpty()) "无参考文档" else "参考文档待建立索引",
                ragIndexedAt = null,
                createdAt = createdAt,
                updatedAt = now
            )
        } catch (error: Throwable) {
            createdFiles.forEach(File::delete)
            throw error
        }
    }

    private fun createImportedWorldBook(
        source: WorldBook,
        cardName: String,
        presetKey: String?,
        presetVersion: Int?,
        now: Long,
        existingNames: List<String>,
        reservedNames: List<String>
    ): WorldBook {
        val fallbackName = "$cardName 世界书"
        val requested = source.name.ifBlank { fallbackName }
        val reserved = source.name.isBlank() && reservedNames.any { NamePolicy.isSame(it, requested) }
        val worldBookName = if (reserved || existingNames.any { NamePolicy.isSame(it, requested) }) {
            NamePolicy.nextCopyName(requested, existingNames + reservedNames)
        } else {
            NamePolicy.normalize(requested)
        }
        return WorldBookReusePolicy.importSource(source, presetKey, presetVersion).copy(
            id = UUID.randomUUID().toString(),
            name = worldBookName,
            entries = source.entries.map { it.copy(id = UUID.randomUUID().toString()) },
            createdAt = now,
            updatedAt = now
        )
    }

    private fun materializeImages(
        images: Map<String, PackagedImage>,
        now: Long,
        createdFiles: MutableList<File>
    ): Map<String, String> {
        val imageDir = File(app.filesDir, "images").also(File::mkdirs)
        return images.mapValues { (_, packaged) ->
            val extension = File(packaged.fileName).extension
                .lowercase()
                .takeIf { it.matches(Regex("[a-z0-9]{1,10}")) }
                ?: "jpg"
            val file = File(imageDir, "card_${now}_${UUID.randomUUID()}.$extension")
            createdFiles += file
            if (packaged.data.startsWith("asset:")) {
                app.assets.open(packaged.data.removePrefix("asset:")).use { input -> file.outputStream().use(input::copyTo) }
            } else {
                file.writeBytes(Base64.decode(packaged.data, Base64.DEFAULT))
            }
            file.absolutePath
        }
    }

    private suspend fun saveNew(card: CharacterCard): CharacterCard {
        try {
            repository.save(card)
        } catch (error: Throwable) {
            cleanupFailedSave(card, error)
            throw error
        }
        return card
    }

    private fun requireResourceFile(path: String, label: String): File =
        File(path).takeIf { it.isFile } ?: error("$label 文件不存在：$path")

    private fun safeFileName(value: String): String =
        value.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "document.txt" }

    private suspend fun cleanupFailedSave(card: CharacterCard, error: Throwable) {
        withContext(kotlinx.coroutines.NonCancellable) {
            try {
                CharacterMediaCleanup.deleteUnreferenced(app.jsonFileStorage, card.assetPaths())
            } catch (cleanup: Exception) {
                error.addSuppressed(cleanup)
            }
        }
    }

    private suspend fun deleteOwnedResources(card: CharacterCard) {
        CharacterMediaCleanup.deleteUnreferenced(app.jsonFileStorage, card.assetPaths())
        ragRepository.deleteChunksBySource(com.example.chatbar.data.local.entity.ChunkSourceType.DOCUMENT, card.id)
    }

}
