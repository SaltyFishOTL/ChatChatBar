package com.example.chatbar.domain.model

import com.example.chatbar.data.local.entity.AppSettings
import com.example.chatbar.data.local.entity.EmbeddingConfig
import com.example.chatbar.data.local.entity.ModelConfig

/** One resolved snapshot for selectors, capability checks, defaults and requests. */
data class EffectiveModelConfiguration(
    val settings: AppSettings,
    val chatModels: List<ModelConfig>,
    val auxiliaryTextModels: List<ModelConfig>,
    val multimodalModels: List<ModelConfig>,
    val embeddingModel: EmbeddingConfig?
) {
    private val resolvable = auxiliaryTextModels + chatModels
    val defaultChatModel: ModelConfig? get() = selectDefaultChatModel(settings, chatModels, resolvable)
    val defaultImageModel: ModelConfig? get() = selectDefaultImageModel(settings, chatModels, resolvable)

    fun chatModel(requestedId: String?): ModelConfig? = selectChatModel(requestedId, settings, chatModels, resolvable)

    fun imageModel(requestedId: String?): ModelConfig? = modelById(requestedId) ?: defaultImageModel

    /** Dedicated bindings follow defaults only when unset; removed models stay errors. */
    fun imageDesignModel(requestedId: String?): ModelConfig? =
        if (requestedId == null) defaultImageModel else modelById(requestedId)

    private fun modelById(id: String?): ModelConfig? =
        resolvable.firstOrNull { it.id == id }

    fun status(requestedChatModelId: String? = null): ModelConfigurationStatus = modelConfigurationStatus(
        default = chatModel(requestedChatModelId),
        embedding = embeddingModel,
        allowCleartextModelApi = settings.allowCleartextModelApi
    )
}
