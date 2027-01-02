package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ModelConfig

/** Resolve task overrides from the original model, before isolated parameters are stripped. */
internal object ThinkingRequestPolicy {
    val legacyKeys = setOf("enable_thinking", "thinking_budget", "max_thinking_tokens")

    fun usesLegacyControls(model: ModelConfig): Boolean {
        if (model.enableThinking != null || model.customParams.keys.any { it in legacyKeys }) return true
        if (!model.reasoningEffort.isNullOrBlank() || "reasoning_effort" in model.customParams) return false
        return model.supportsDisableThinking
    }

    /** 模型配置本身是否已显式关闭思考（如 customParams["enable_thinking"] = false 或 enableThinking = false）。 */
    fun isExplicitlyDisabled(model: ModelConfig): Boolean {
        if (model.enableThinking == false) return true
        val custom = model.customParams["enable_thinking"] as? com.example.chatbar.data.local.entity.ParamValue.BooleanValue
        return custom?.value == false && model.enableThinking != true
    }

    fun taskEffort(
        disableThinking: Boolean,
        enableThinking: Boolean?,
        thinkingBudget: Int?,
        maxThinkingTokens: Int?,
        reasoningEffort: String?
    ): String? = when {
        disableThinking || enableThinking == false -> "none"
        !reasoningEffort.isNullOrBlank() -> reasoningEffort
        thinkingBudget != null || maxThinkingTokens != null || enableThinking == true -> "low"
        else -> null
    }
}
