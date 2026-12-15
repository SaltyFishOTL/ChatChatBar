package com.example.chatbar

import android.app.Application
import android.util.Log
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.domain.service.StreamingNotificationManager
import com.example.chatbar.data.repository.*
import com.example.chatbar.domain.rag.*
import com.example.chatbar.domain.chat.*
import com.example.chatbar.domain.card.*
import com.example.chatbar.domain.community.CommunityService
import com.example.chatbar.domain.deletion.DeletionCoordinator
import com.example.chatbar.domain.draft.EditorDraftAssetService
import com.example.chatbar.domain.model.*
import com.example.chatbar.domain.image.*
import com.example.chatbar.domain.moment.*
import com.example.chatbar.domain.memory.LongTermMemoryService
import com.example.chatbar.domain.memory.LongTermMemoryAutoMaintenanceCoordinator
import com.example.chatbar.domain.search.*
import com.example.chatbar.domain.update.AppUpdateChecker
import com.example.chatbar.domain.update.AppUpdateManager
import com.example.chatbar.domain.update.DanbooruCatalogUpdateChecker
import com.example.chatbar.domain.update.DanbooruCatalogUpdateManager
import com.example.chatbar.domain.update.UpdateCenterChecker
import com.example.chatbar.domain.community.CommunityPreviewCache
import com.example.chatbar.domain.voice.*
import com.example.chatbar.domain.backup.AppBackupBootstrap
import com.example.chatbar.domain.backup.AppBackupService
import com.example.chatbar.domain.voice.qq.QqVoiceGestureGatewayRegistry
import com.example.chatbar.domain.voice.qq.QqVoiceTransferCoordinator
import com.example.chatbar.domain.voice.qq.QqVoiceTransferNotificationManager
import com.example.chatbar.domain.worldbook.*
import com.example.chatbar.utils.diagnostics.CrashReportManager
import com.example.chatbar.data.security.FishAudioCredentialStore
import com.example.chatbar.data.security.LlmApiAccountStore
import com.example.chatbar.data.repository.LlmApiAccountRepository
import com.example.chatbar.data.security.NovelAiCredentialStore
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * App Application class - 初始化并持有所有的全局仓库和域服务实例
 */
class ChatBarApp : Application() {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val streamingStopRequested = MutableStateFlow(false)
    private val persistentInitializationMutex = Mutex()
    val backupStartupError = MutableStateFlow<String?>(null)
    val backupStartupNotice = MutableStateFlow<String?>(null)
    val backupStartupReady = MutableStateFlow(false)
    val dependenciesReady = MutableStateFlow(false)
    private var backupRestoreActive = false
    private var studioDraftWarmup: Job? = null
    lateinit var appBackupService: AppBackupService
        private set
    
    // 存储与数据仓库
    lateinit var jsonFileStorage: JsonFileStorage
        private set
    lateinit var characterRepository: CharacterRepository
        private set
    lateinit var chatRepository: ChatRepository
        private set
    lateinit var modelRepository: ModelRepository
        private set
    lateinit var formatCardRepository: FormatCardRepository
        private set
    lateinit var saveSlotRepository: SaveSlotRepository
        private set
    lateinit var saveSlotPackageStorage: SaveSlotPackageStorage
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var ragRepository: RagRepository
        private set
    internal val sessionCopyService by lazy {
        com.example.chatbar.domain.chat.SessionCopyService(
            chatRepository, memoryRepository, longTermMemoryService, ragRepository,
            voiceMessageRepository, fishAudioStorage, saveSlotPackageStorage, replyRemovalCoordinator
        )
    }

    lateinit var memoryRepository: MemoryRepository
        private set
    lateinit var worldBookRepository: WorldBookRepository
        private set
    lateinit var editorDraftRepository: EditorDraftRepository
        private set
    lateinit var momentRepository: MomentRepository
        private set
    lateinit var voiceMessageRepository: VoiceMessageRepository
        private set
    lateinit var novelAiStudioRepository: NovelAiStudioRepository
        private set
    internal val studioImageLoader by lazy {
        com.example.chatbar.ui.imageprompt.createStudioImageLoader(this, applicationScope)
    }
    lateinit var novelAiDesignConversationRepository: NovelAiDesignConversationRepository
        private set
    // 领域层服务
    lateinit var chunkingEngine: ChunkingEngine
        private set
    lateinit var embeddingService: EmbeddingService
        private set
    lateinit var vectorSearchEngine: VectorSearchEngine
        private set
    lateinit var ragManager: RagManager
        private set
    lateinit var retrievalPlanner: RetrievalPlanner
        private set
    lateinit var promptAssembler: PromptAssembler
        private set
    lateinit var contextWindowManager: ContextWindowManager
        private set
    lateinit var longTermMemoryService: LongTermMemoryService
        private set
    lateinit var longTermMemoryAutoMaintenanceCoordinator: LongTermMemoryAutoMaintenanceCoordinator
        private set
    lateinit var storyOutlineCoordinator: com.example.chatbar.domain.chat.StoryOutlineCoordinator
        private set
    lateinit var speakerTagHistoryService: SpeakerTagHistoryService
        private set
    lateinit var worldBookEngine: WorldBookEngine
        private set
    lateinit var streamingChatService: StreamingChatService
        private set
    lateinit var messageFormatRepairService: MessageFormatRepairService
        private set
    lateinit var imageUnderstandingService: ImageUnderstandingService
        private set
    lateinit var characterCardTransferService: CharacterCardTransferService
        private set
    lateinit var characterAutoFillService: CharacterAutoFillService
        private set
    lateinit var formatCardAutoFillService: FormatCardAutoFillService
        private set
    lateinit var characterAppearanceImageService: CharacterAppearanceImageService
        private set
    lateinit var characterRewriteService: CharacterRewriteService
        private set
    lateinit var formatCardTransferService: FormatCardTransferService
        private set
    lateinit var worldBookTransferService: WorldBookTransferService
        private set
    lateinit var modelTemplateTransferService: ModelTemplateTransferService
        private set
    lateinit var sharedImportCoordinator: SharedImportCoordinator
        private set
    lateinit var presetCatalogService: PresetCatalogService
        private set
    lateinit var characterSessionService: CharacterSessionService
        private set
    lateinit var deletionCoordinator: DeletionCoordinator
        private set
    lateinit var editorDraftAssetService: EditorDraftAssetService
        private set
    lateinit var presetModelCatalogService: PresetModelCatalogService
        private set
    lateinit var novelAiStyleCatalogService: NovelAiStyleCatalogService
        private set
    lateinit var effectiveModelResolver: EffectiveModelResolver
        private set
    lateinit var novelAiCredentialStore: NovelAiCredentialStore
        private set
    lateinit var novelAiPromptDesigner: NovelAiPromptDesigner
        private set
    lateinit var novelAiImageService: NovelAiImageService
        private set
    lateinit var novelAiAccountService: NovelAiAccountService
        private set
    lateinit var novelAiPromptTokenCounter: NovelAiPromptTokenCounter
        private set
    lateinit var novelAiImageStorage: NovelAiImageStorage
        private set
    lateinit var novelAiStudioAssetStorage: NovelAiStudioAssetStorage
        private set
    lateinit var novelAiVibeEncodingService: NovelAiVibeEncodingService
        private set
    lateinit var novelAiDanbooruTagCatalog: DanbooruTagCatalog
        private set
    lateinit var novelAiPromptTranslationService: NovelAiPromptTranslationService
        private set
    internal lateinit var novelAiTagSuggestionService: NovelAiTagSuggestionService
        private set
    lateinit var fishAudioCredentialStore: FishAudioCredentialStore
        private set
    lateinit var llmApiAccountRepository: LlmApiAccountRepository
        private set
    lateinit var fishAudioStorage: FishAudioStorage
        private set
    lateinit var fishAudioService: FishAudioService
        private set
    lateinit var fishAudioTagService: FishAudioTagService
        private set
    lateinit var voicePlaybackController: VoicePlaybackController
        private set
    internal lateinit var replyRemovalCoordinator: com.example.chatbar.domain.deletion.ReplyRemovalCoordinator
        private set
    lateinit var qqVoiceTransferCoordinator: QqVoiceTransferCoordinator
        private set
    lateinit var qqVoiceGestureGateway: QqVoiceGestureGatewayRegistry
        private set
    lateinit var fishAudioGenerationCoordinator: FishAudioGenerationCoordinator
        private set
    lateinit var searchBackend: SearchBackend
        private set
    lateinit var characterResearchPlanner: CharacterResearchPlanner
        private set
    lateinit var researchBriefSummarizer: LlmResearchBriefSummarizer
        private set
    lateinit var characterResearchService: CharacterResearchService
        private set
    lateinit var worldBookResearchService: WorldBookResearchService
        private set
    lateinit var worldBookAiService: WorldBookAiService
        private set
    lateinit var appUpdateChecker: AppUpdateChecker
        private set
    lateinit var appUpdateManager: AppUpdateManager
        private set
    lateinit var danbooruCatalogUpdateChecker: DanbooruCatalogUpdateChecker
        private set
    lateinit var danbooruCatalogUpdateManager: DanbooruCatalogUpdateManager
        private set
    lateinit var updateCenterChecker: UpdateCenterChecker
        private set
    lateinit var communityService: CommunityService
        private set
    lateinit var momentGenerationService: MomentGenerationService
        private set
    lateinit var momentScheduler: MomentScheduler
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        applicationScope.launch {
            try {
                com.example.chatbar.domain.chat.SaveSlotRestoreJournal.recoverOnStartup(this@ChatBarApp)
                backupRestoreActive = AppBackupBootstrap.applyPending(this@ChatBarApp)
                backupStartupNotice.value = AppBackupBootstrap.recoveryNotice
                withContext(Dispatchers.Main) {
                    initializeDependencies()
                }
                replyRemovalCoordinator.recoverPendingTimelines()
                withContext(Dispatchers.Main) {
                    dependenciesReady.value = true
                    if (!backupRestoreActive) backupStartupReady.value = true
                }
            } catch (error: Exception) {
                if (backupRestoreActive) {
                    failBackupInitialization(error)
                } else {
                    backupStartupError.value = "存档恢复未完成。原数据或回滚备份已保留，请关闭并重新打开 APP 重试。\n" + error.message
                }
            }
        }
    }

    private fun initializeDependencies() {
        CrashReportManager.initialize(this)

        // 1. 初始化文件存储
        jsonFileStorage = JsonFileStorage(this)
        
        // 2. 初始化各个仓库
        characterRepository = CharacterRepository(jsonFileStorage)
        chatRepository = ChatRepository(jsonFileStorage)
        llmApiAccountRepository = LlmApiAccountRepository(LlmApiAccountStore(this))
        modelRepository = ModelRepository(jsonFileStorage, llmApiAccountRepository) { !backupRestoreActive }
        formatCardRepository = FormatCardRepository(jsonFileStorage)
        saveSlotPackageStorage = SaveSlotPackageStorage(this)
        saveSlotRepository = SaveSlotRepository(jsonFileStorage, saveSlotPackageStorage)
        settingsRepository = SettingsRepository(jsonFileStorage, llmApiAccountRepository) {
            !backupRestoreActive && modelRepository.canMoveLegacyDefaultKey
        }
        momentRepository = MomentRepository(jsonFileStorage)
        voiceMessageRepository = VoiceMessageRepository(jsonFileStorage, chatRepository::getMessage)
        novelAiCredentialStore = NovelAiCredentialStore(this)
        fishAudioCredentialStore = FishAudioCredentialStore(this)
        ragRepository = RagRepository(jsonFileStorage)
        memoryRepository = MemoryRepository(jsonFileStorage)
        worldBookRepository = WorldBookRepository(jsonFileStorage)
        editorDraftRepository = EditorDraftRepository(jsonFileStorage)
        novelAiImageStorage = NovelAiImageStorage(this)
        novelAiStudioRepository = NovelAiStudioRepository(
            jsonFileStorage, novelAiImageStorage,
            java.io.File(noBackupFilesDir, "novelai-history-index.sqlite"),
            java.io.File(cacheDir, "novelai-history-index.sqlite")
        )
        if (!backupRestoreActive) {
            studioDraftWarmup = applicationScope.launch {
                coroutineScope {
                    launch { warmStudio { novelAiStudioRepository.loadDraft() } }
                    launch { warmStudio { novelAiStudioRepository.initializeHistoryUndo() } }
                    launch { warmStudio { novelAiStudioRepository.loadGuidanceCheckpoint() } }
                }
            }
            applicationScope.launch {
                warmStudio { novelAiStudioRepository.warmRecentFromExistingIndex() }
            }
        }
        novelAiDesignConversationRepository = NovelAiDesignConversationRepository(jsonFileStorage)
        appBackupService = AppBackupService(this, applicationScope, settleReplyRemovals = { replyRemovalCoordinator.resumePending() }) {
            persistentInitializationMutex.withLock { novelAiStudioRepository.flushLatestDraft() }
        }
        editorDraftAssetService = EditorDraftAssetService(this, jsonFileStorage)

        // 3. 初始化 RAG 服务和其它引擎
        chunkingEngine = ChunkingEngine()
        embeddingService = EmbeddingService {
            settingsRepository.currentAppSettings.allowCleartextModelApi
        }
        vectorSearchEngine = VectorSearchEngine()
        
        streamingChatService = StreamingChatService(
            experimentalApiModeEnabled = { settingsRepository.currentAppSettings.experimentalApiModeEnabled },
            allowCleartextHttp = { settingsRepository.currentAppSettings.allowCleartextModelApi }
        )
        fishAudioStorage = FishAudioStorage(this)
        fishAudioService = FishAudioService(fishAudioStorage)
        fishAudioTagService = FishAudioTagService(streamingChatService)
        voicePlaybackController = VoicePlaybackController(this)
        replyRemovalCoordinator = com.example.chatbar.domain.deletion.ReplyRemovalCoordinator(
            jsonFileStorage, chatRepository, voiceMessageRepository, fishAudioStorage, novelAiImageStorage,
            voicePlaybackController, ragRepository
        ) { sessionId ->
            longTermMemoryAutoMaintenanceCoordinator.enqueue(
                sessionId, com.example.chatbar.domain.memory.MemoryMaintenanceTrigger.MESSAGE_DELETED
            )
        }
        qqVoiceTransferCoordinator = QqVoiceTransferCoordinator()
        qqVoiceGestureGateway = QqVoiceGestureGatewayRegistry()
        val novelAiCodexJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }
        val novelAiCodexLoad = NovelAiCodexCatalogService(this, novelAiCodexJson).load()
        novelAiCodexLoad.fatalError?.let { Log.e("ChatBarApp", it) }
        novelAiCodexLoad.errors.forEach { Log.w("ChatBarApp", it) }
        val novelAiCodexSearchEngine = NovelAiCodexSearchEngine(
            catalog = novelAiCodexLoad.catalog,
            unavailableReason = novelAiCodexLoad.fatalError.orEmpty()
        )
        novelAiDanbooruTagCatalog = DanbooruTagCatalog(this)
        val novelAiPromptWordDictionary = NovelAiPromptWordDictionary.fromAssets(this)
        novelAiTagSuggestionService = NovelAiTagSuggestionService(
            novelAiDanbooruTagCatalog, novelAiPromptWordDictionary, applicationScope
        )
        novelAiPromptTranslationService = NovelAiPromptTranslationService(
            wordDictionary = novelAiPromptWordDictionary,
            tagLookup = novelAiDanbooruTagCatalog
        )
        novelAiPromptDesigner = NovelAiPromptDesigner(
            chatService = streamingChatService,
            tagResearchService = NovelAiTagResearchService(
                planner = LlmNovelAiTagSearchPlanner(streamingChatService),
                searchClient = novelAiDanbooruTagCatalog,
                codexSearcher = novelAiCodexSearchEngine
            ),
            promptPostProcessor = NovelAiPromptPostProcessor(novelAiCodexLoad.catalog.rewriteRules),
            imageUnderstandingServiceProvider = {
                if (::imageUnderstandingService.isInitialized) imageUnderstandingService else null
            }
        )
        novelAiImageService = NovelAiImageService()
        novelAiAccountService = NovelAiAccountService()
        novelAiPromptTokenCounter = NovelAiPromptTokenCounter(this)
        novelAiStudioAssetStorage = NovelAiStudioAssetStorage(this)
        novelAiVibeEncodingService = NovelAiVibeEncodingService(this)
        searchBackend = MediaWikiSearchBackend()
        characterResearchPlanner = CharacterResearchPlanner(streamingChatService)
        researchBriefSummarizer = LlmResearchBriefSummarizer(streamingChatService)
        appUpdateChecker = AppUpdateChecker()
        appUpdateManager = AppUpdateManager(this, applicationScope)
        danbooruCatalogUpdateChecker = DanbooruCatalogUpdateChecker(novelAiDanbooruTagCatalog)
        danbooruCatalogUpdateManager = DanbooruCatalogUpdateManager(
            scope = applicationScope,
            catalog = novelAiDanbooruTagCatalog
        )
        updateCenterChecker = UpdateCenterChecker(appUpdateChecker, danbooruCatalogUpdateChecker)

        ragManager = RagManager(
            chunkingEngine = chunkingEngine,
            embeddingService = embeddingService,
            vectorSearch = vectorSearchEngine,
            ragRepository = ragRepository
        )
        retrievalPlanner = RetrievalPlanner(streamingChatService)
        
        promptAssembler = PromptAssembler()
        contextWindowManager = ContextWindowManager()
        longTermMemoryService = LongTermMemoryService(
            chatRepository = chatRepository,
            memoryRepository = memoryRepository,
            settingsRepository = settingsRepository,
            streamingChatService = streamingChatService,
            contextWindowManager = contextWindowManager
        )
        momentGenerationService = MomentGenerationService(
            chatService = streamingChatService,
            promptDesigner = novelAiPromptDesigner,
            imageService = novelAiImageService,
            imageStorage = novelAiImageStorage,
            novelAiCredentials = novelAiCredentialStore,
            compiledMemoryProvider = { session ->
                if (session.longTermMemoryEnabled) {
                    longTermMemoryService.promptView(session.id).fullText
                } else {
                    ""
                }
            }
        )
        speakerTagHistoryService = SpeakerTagHistoryService(
            characterRepository,
            chatRepository
        )
        worldBookEngine = WorldBookEngine()

        val transferJson = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
        presetModelCatalogService = PresetModelCatalogService(this, transferJson)
        novelAiStyleCatalogService = NovelAiStyleCatalogService(this, transferJson)
        effectiveModelResolver = EffectiveModelResolver(modelRepository, settingsRepository, presetModelCatalogService, llmApiAccountRepository)
        fishAudioGenerationCoordinator = FishAudioGenerationCoordinator(
            scope = applicationScope,
            chatRepository = chatRepository,
            characterRepository = characterRepository,
            settingsRepository = settingsRepository,
            voiceRepository = voiceMessageRepository,
            credentials = fishAudioCredentialStore,
            fishAudioService = fishAudioService,
            tagService = fishAudioTagService,
            modelResolver = effectiveModelResolver,
            storage = fishAudioStorage,
            playback = voicePlaybackController
        )
        longTermMemoryAutoMaintenanceCoordinator = LongTermMemoryAutoMaintenanceCoordinator(
            context = this,
            scope = applicationScope,
            chatRepository = chatRepository,
            settingsRepository = settingsRepository,
            modelResolver = effectiveModelResolver,
            memoryService = longTermMemoryService
        )
        storyOutlineCoordinator = com.example.chatbar.domain.chat.StoryOutlineCoordinator(
            applicationScope, chatRepository, streamingChatService
        )
        messageFormatRepairService = MessageFormatRepairService(streamingChatService)
        momentScheduler = MomentScheduler(
            context = this,
            scope = applicationScope,
            settingsRepository = settingsRepository,
            characterRepository = characterRepository,
            chatRepository = chatRepository,
            momentRepository = momentRepository,
            modelResolver = effectiveModelResolver,
            generationService = momentGenerationService
        )
        imageUnderstandingService = ImageUnderstandingService(effectiveModelResolver, streamingChatService)
        val characterReferenceDocumentRetriever = RagCharacterReferenceDocumentRetriever(
            chunkingEngine = chunkingEngine,
            embeddingService = embeddingService,
            vectorSearch = vectorSearchEngine,
            embeddingConfigProvider = { effectiveModelResolver.embeddingModel() }
        )
        val manualWebPageRetriever = HttpManualWebPageRetriever()
        characterResearchService = CharacterResearchService(
            settingsProvider = { settingsRepository.getAppSettings() },
            planner = characterResearchPlanner,
            backend = searchBackend,
            summarizer = researchBriefSummarizer,
            referenceDocumentRetriever = characterReferenceDocumentRetriever,
            manualWebPageRetriever = manualWebPageRetriever
        )
        worldBookResearchService = WorldBookResearchService(
            settingsProvider = { settingsRepository.getAppSettings() },
            chatService = streamingChatService,
            backend = searchBackend,
            referenceRetriever = characterReferenceDocumentRetriever,
            manualRetriever = manualWebPageRetriever
        )
        worldBookAiService = WorldBookAiService(
            modelResolver = effectiveModelResolver,
            chatService = streamingChatService,
            researchService = worldBookResearchService
        )
        characterAutoFillService = CharacterAutoFillService(
            effectiveModelResolver,
            streamingChatService,
            characterResearchService,
            imageUnderstandingService
        )
        formatCardAutoFillService = FormatCardAutoFillService(
            effectiveModelResolver,
            streamingChatService,
            settingsProvider = { settingsRepository.getAppSettings() }
        )
        characterAppearanceImageService = CharacterAppearanceImageService(
            effectiveModelResolver,
            streamingChatService,
            settingsProvider = { settingsRepository.getAppSettings() }
        )
        characterRewriteService = CharacterRewriteService(effectiveModelResolver, streamingChatService, characterResearchService)
        worldBookTransferService = WorldBookTransferService(worldBookRepository, transferJson)
        characterCardTransferService = CharacterCardTransferService(this, characterRepository, worldBookRepository, formatCardRepository, ragRepository, transferJson)
        formatCardTransferService = FormatCardTransferService(formatCardRepository, transferJson)
        modelTemplateTransferService = ModelTemplateTransferService(modelRepository, transferJson)
        sharedImportCoordinator = SharedImportCoordinator(this, applicationScope)
        communityService = CommunityService(
            app = this,
            characterRepository = characterRepository,
            formatCardRepository = formatCardRepository,
            worldBookRepository = worldBookRepository,
            characterTransfers = characterCardTransferService,
            formatTransfers = formatCardTransferService,
            worldBookTransfers = worldBookTransferService,
            json = transferJson
        )
        applicationScope.launch {
            backupStartupReady.filter { it }.first()
            replyRemovalCoordinator.runCleanup()
        }
        applicationScope.launch {
            backupStartupReady.filter { it }.first()
            communityService.monitorEnabledStatus()
        }
        applicationScope.launch {
            backupStartupReady.filter { it }.first()
            communityService.enabled.collect { enabled ->
                if (enabled) {
                    runCatching {
                        communityService.prefetchFirstItemsPage()?.let { page ->
                            CommunityPreviewCache.prefetchItems(this@ChatBarApp, communityService, page.items)
                        }
                    }.onFailure { error ->
                        Log.w(TAG, "Community warm prefetch failed", error)
                        communityService.clearWarmCache()
                    }
                } else {
                    communityService.clearWarmCache()
                }
            }
        }
        presetCatalogService = PresetCatalogService(
            this,
            jsonFileStorage,
            characterCardTransferService,
            formatCardTransferService,
            worldBookTransferService,
            ragRepository,
            transferJson
        )
        characterSessionService = CharacterSessionService(characterRepository, chatRepository, formatCardRepository)
        deletionCoordinator = DeletionCoordinator(
            jsonFileStorage,
            characterRepository,
            chatRepository,
            saveSlotRepository,
            ragRepository,
            memoryRepository,
            momentRepository,
            novelAiImageStorage,
            voiceMessageRepository,
            fishAudioStorage,
            voicePlaybackController,
            fishAudioGenerationCoordinator,
            longTermMemoryAutoMaintenanceCoordinator,
            storyOutlineCoordinator,
            editorDraftAssetService,
            editorDraftRepository,
        )
        StreamingNotificationManager.init(this)
        QqVoiceTransferNotificationManager.init(this)
        initializePersistentState()
    }

    fun initializePersistentState() = applicationScope.launch {
        persistentInitializationMutex.withLock {
            try {
                initializePersistentStateLocked()
                if (backupRestoreActive) {
                    AppBackupBootstrap.initializationSucceeded(this@ChatBarApp)
                    backupRestoreActive = false
                    try {
                        modelRepository.retryLlmKeyMigration()
                        settingsRepository.retrySiliconFlowKeyMigration()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        Log.w(TAG, "旧对话 API 密钥将在下次启动时继续迁移")
                    }
                    backupStartupReady.value = true
                    backupStartupNotice.value = "全量存档恢复成功。通知、电池和无障碍等系统授权需要在新机重新确认。"
                }
                momentScheduler.kick("startup")
            } catch (error: JsonFileStorage.SingletonReadException) {
                // JsonFileStorage publishes a safe UI error; do not log JSON/credentials from its cause.
                Log.e(TAG, error.message.orEmpty())
                if (backupRestoreActive) failBackupInitialization(error)
            } catch (error: Exception) {
                if (backupRestoreActive) failBackupInitialization(error) else throw error
            }
        }
    }

    private suspend fun initializePersistentStateLocked() {
        if (backupRestoreActive) novelAiStudioRepository.invalidateHistoryIndex()
        jsonFileStorage.deleteSingleton("novelai_prompt_translation_cache")
        saveSlotRepository.resumePendingDeletions()
        jsonFileStorage.playerAvatarMedia.collectSafely()
        deletionCoordinator.resumePending()
        CharacterSpeakerMigration(jsonFileStorage, characterRepository).run()
        speakerTagHistoryService.resumePending()
        WorldBookMigration(
            jsonFileStorage,
            characterRepository,
            worldBookRepository
        ).run()
        presetCatalogService.initialize()
        modelRepository.initialize()
        ModelConfigurationMigration(
            jsonFileStorage,
            modelRepository,
            settingsRepository,
            presetModelCatalogService
        ).run()
        settingsRepository.initialize()
        studioDraftWarmup?.join()
        // Retry any failed early read under the persistent startup error/restore handling.
        novelAiStudioRepository.loadDraft()
        novelAiStudioRepository.initializeHistoryUndo()
        novelAiStudioRepository.loadGuidanceCheckpoint()
        voiceMessageRepository.initialize()
        fishAudioStorage.cleanupPartialFiles()
        saveSlotPackageStorage.cleanupPartialFiles()
        try {
            voiceMessageRepository.withPersistedAudioPaths { fishAudioStorage.cleanupOrphanFiles(it, jsonFileStorage) }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            Log.w(TAG, "Skipped orphan audio cleanup because ownership could not be verified")
        }
        momentRepository.initialize()
        withContext(Dispatchers.IO) {
            com.example.chatbar.domain.image.NovelAiInlinePayloadStore(filesDir).cleanStaleTemporaryFiles()
        }
        novelAiDesignConversationRepository.initialize()
        val studioDraft = novelAiStudioRepository.loadDraft()
        val studioUndo = novelAiStudioRepository.loadUndoDraft()
        val studioGuidanceCheckpoint = novelAiStudioRepository.loadGuidanceCheckpoint()
        novelAiStudioAssetStorage.cleanupOrphans(
            studioDraft.imageGuidance.ownedAssetPaths() +
                studioUndo?.imageGuidance?.ownedAssetPaths().orEmpty() +
                studioGuidanceCheckpoint?.ownedAssetPaths().orEmpty()
        )
    }

    private suspend fun warmStudio(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Studio warmup: ${error.javaClass.simpleName}")
        }
    }

    private fun failBackupInitialization(error: Exception) {
        val rolledBack = runCatching { AppBackupBootstrap.initializationFailed(this) }.isSuccess
        backupStartupError.value = if (rolledBack) {
            "恢复初始化失败，已回滚原数据。请关闭并重新打开 APP。\n" + error.message
        } else {
            "恢复初始化失败，回滚尚未完成。原数据备份已保留，请关闭并重新打开 APP 重试。"
        }
    }
    
    companion object {
        private const val TAG = "ChatBarApp"
        lateinit var instance: ChatBarApp
            private set
        var batteryOptimizationHintShown = false
    }
}
