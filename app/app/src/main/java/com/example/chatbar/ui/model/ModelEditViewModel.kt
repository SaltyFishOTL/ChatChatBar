package com.example.chatbar.ui.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.entity.FormatPromptPosition
import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.ModelTemplate
import com.example.chatbar.data.local.entity.ParamValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import com.example.chatbar.domain.model.GeminiOpenAiEndpoint
import com.example.chatbar.domain.model.ModelDiscoveryService
import com.example.chatbar.domain.model.canonicalLlmApiEndpoint
import com.example.chatbar.domain.model.hasConfiguredAuthentication
import com.example.chatbar.data.local.entity.LlmApiAccount

/**
 * 大模型连接设置编辑器 ViewModel
 */
class ModelEditViewModel(private val modelId: String?) : ViewModel() {
    private val draftId = modelId ?: java.util.UUID.randomUUID().toString()
    private val modelRepository = ChatBarApp.instance.modelRepository
    private val llmAccounts = ChatBarApp.instance.llmApiAccountRepository
    private val modelResolver = ChatBarApp.instance.effectiveModelResolver
    val apiAccounts = llmAccounts.accounts

    private val _modelConfig = MutableStateFlow<ModelConfig?>(null)
    val modelConfig: StateFlow<ModelConfig?> = _modelConfig.asStateFlow()

    val availableMultimodalModels: StateFlow<List<ModelConfig>> =
        ChatBarApp.instance.effectiveModelResolver.observeConfiguration()
            .map { configuration -> configuration.multimodalModels.filter { it.id != modelId } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // 编辑器表单状态
    var displayName by mutableStateOf("")
    private var baseUrlDraft by mutableStateOf("")
    var baseUrl: String
        get() = baseUrlDraft
        set(value) {
            if (value != baseUrlDraft) invalidateModelDiscovery()
            if (canonicalLlmApiEndpoint(value) != canonicalLlmApiEndpoint(baseUrlDraft)) {
                apiKeyDraft = ""
            }
            baseUrlDraft = value
        }
    private var apiKeyDraft by mutableStateOf("")
    var apiKey: String
        get() = apiKeyDraft
        set(value) {
            if (value != apiKeyDraft) invalidateModelDiscovery()
            apiKeyDraft = value
        }
    var modelName by mutableStateOf("")
    var llmAccountId by mutableStateOf<String?>(null)
        private set
    var templateType by mutableStateOf(ModelTemplate.OPENAI)
    var isMultimodal by mutableStateOf(false)
    var selectableForChat by mutableStateOf(true)
    var visionModelId by mutableStateOf<String?>(null)
        private set
    var stagedVisionModel by mutableStateOf<ModelConfig?>(null)
        private set
    var isSaving by mutableStateOf(false)
        private set
    var saveError by mutableStateOf<String?>(null)
        private set
    var formatPromptPosition by mutableStateOf(FormatPromptPosition.BOTH)
    val customParamsMap = mutableStateMapOf<String, ParamValue>()

    var discoveredModelIds by mutableStateOf<List<String>>(emptyList())
        private set
    var isDiscoveringModels by mutableStateOf(false)
        private set
    var modelDiscoveryError by mutableStateOf<String?>(null)
        private set
    var showModelPicker by mutableStateOf(false)
    private var discoveryJob: Job? = null
    private var discoveryGeneration = 0L
    private val discoveryService = ModelDiscoveryService()

    fun selectLlmAccount(account: LlmApiAccount?) {
        if (llmAccountId == account?.id &&
            (account == null || canonicalLlmApiEndpoint(baseUrl) == account.baseUrl)
        ) return
        invalidateModelDiscovery()
        llmAccountId = account?.id
        apiKey = ""
        if (account != null) baseUrl = account.baseUrl
        saveError = null
    }

    private fun invalidateModelDiscovery() {
        discoveryGeneration++
        discoveryJob?.cancel()
        discoveredModelIds = emptyList()
        isDiscoveringModels = false
        modelDiscoveryError = null
        showModelPicker = false
    }

    fun openModelPicker() {
        showModelPicker = true
        if (discoveredModelIds.isEmpty() && !isDiscoveringModels) fetchAvailableModels()
    }

    fun fetchAvailableModels() {
        if (isDiscoveringModels) return
        discoveryGeneration++
        modelDiscoveryError = null
        showModelPicker = true
        val generation = discoveryGeneration
        val draft = draftModel()
        isDiscoveringModels = true
        discoveryJob = viewModelScope.launch {
            try {
                val settings = ChatBarApp.instance.settingsRepository.getAppSettings()
                val connection = modelResolver.resolveChatConnection(draft, settings)
                require(draft.llmAccountId == null || connection.baseUrl.isNotBlank()) {
                    "当前模型的对话 API 账户不可用，请重新选择"
                }
                require(!draft.requiresExplicitApiKey || connection.hasConfiguredAuthentication(settings)) {
                    "请配置可用账户或填写此接口的 API Key"
                }
                val ids = discoveryService.fetch(
                    connection.baseUrl,
                    connection.apiKey,
                    settings.allowCleartextModelApi
                )
                if (generation == discoveryGeneration) {
                    discoveredModelIds = ids
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == discoveryGeneration) {
                    modelDiscoveryError = e.message ?: "获取模型列表失败，请重试"
                }
            } finally {
                if (generation == discoveryGeneration) isDiscoveringModels = false
            }
        }
    }

    fun selectDiscoveredModel(id: String) {
        if (id !in discoveredModelIds) return
        modelName = id
        if (displayName.isBlank()) displayName = id
        showModelPicker = false
    }

    fun selectVisionModel(id: String?) {
        visionModelId = id
        saveError = null
    }

    fun stageVisionModel(model: ModelConfig) {
        stagedVisionModel = model
        selectVisionModel(model.id)
    }

    init {
        loadModelConfig()
    }

    private fun loadModelConfig() {
        viewModelScope.launch {
            if (modelId != null) {
                val config = modelRepository.getModel(modelId)
                _modelConfig.value = config
                if (config != null) {
                    displayName = config.displayName
                    llmAccountId = config.llmAccountId
                    baseUrl = config.baseUrl
                    apiKey = config.apiKey.takeIf { config.llmAccountId == null }.orEmpty()
                    modelName = config.modelName
                    templateType = config.templateType
                    isMultimodal = config.isMultimodal
                    selectableForChat = config.selectableForChat
                    visionModelId = config.visionModelId
                    formatPromptPosition = config.formatPromptPosition
                    customParamsMap.putAll(config.customParams)
                }
            } else {
                applyTemplateDefaults(ModelTemplate.OPENAI)
            }
        }
    }

    /**
     * 根据选择的模板，自动填充默认参数
     */
    fun applyTemplateDefaults(template: ModelTemplate) {
        val accountBaseUrl = baseUrl.takeIf { llmAccountId != null }
        templateType = template
        customParamsMap.clear()
        
        // 默认通用参数配置
        customParamsMap["temperature"] = ParamValue.NumberValue(1.0)

        when (template) {
            ModelTemplate.OPENAI -> {
                baseUrl = "https://api.openai.com/v1"
                modelName = "gpt-4o-mini"
            }
            ModelTemplate.CLAUDE -> {
                baseUrl = "https://api.anthropic.com/v1"
                modelName = "claude-3-5-sonnet-latest"
            }
            ModelTemplate.GEMINI -> {
                baseUrl = GeminiOpenAiEndpoint.BASE_URL
                modelName = "gemini-3.5-flash-lite"
            }
            ModelTemplate.CUSTOM -> {
                // 自定义保持空白
                baseUrl = ""
                modelName = ""
            }
        }
        if (accountBaseUrl != null) baseUrl = accountBaseUrl
    }

    /**
     * 保存模型配置
     */
    fun saveModelConfig(onSuccess: () -> Unit) {
        if (isSaving || displayName.isBlank() || baseUrl.isBlank() || modelName.isBlank()) return
        isSaving = true
        saveError = null
        val original = _modelConfig.value
        val config = draftModel()
        val staged = stagedVisionModel?.takeIf { it.id == config.visionModelId }
        viewModelScope.launch {
            try {
                if (staged != null) {
                    modelRepository.saveModelWithVision(config, staged)
                } else {
                    val expectedVision = if (config.visionModelId != null && config.visionModelId != original?.visionModelId) {
                        val saved = modelRepository.getModel(config.visionModelId)
                            ?: throw IllegalArgumentException("已保存的视觉模型不存在，请重新选择")
                        val settings = ChatBarApp.instance.settingsRepository.getAppSettings()
                        require(modelResolver.boundVisionModel(saved.id, settings) != null) {
                            "请先给所选视觉模型填写它自己的 API Key，或使用图片解析模型的添加入口"
                        }
                        saved
                    } else null
                    modelRepository.saveModel(config, expectedVision)
                }
                onSuccess()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                saveError = e.message ?: "模型配置无法保存"
            } catch (_: Exception) {
                saveError = "保存模型失败，请重试"
            } finally {
                isSaving = false
            }
        }
    }

    private fun draftModel(): ModelConfig = (_modelConfig.value ?: ModelConfig(
        id = draftId,
        displayName = displayName,
        baseUrl = baseUrl,
        apiKey = "",
        modelName = modelName,
        createdAt = System.currentTimeMillis()
    )).copy(
        displayName = displayName,
        baseUrl = baseUrl,
        apiKey = apiKey.trim().takeIf { llmAccountId == null }.orEmpty(),
        llmAccountId = llmAccountId,
        modelName = modelName,
        templateType = templateType,
        isMultimodal = isMultimodal,
        selectableForChat = selectableForChat,
        visionModelId = visionModelId.takeIf { !isMultimodal },
        formatPromptPosition = formatPromptPosition,
        customParams = customParamsMap.toMap()
    )
}
