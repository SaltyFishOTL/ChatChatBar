package com.example.chatbar.ui.model

import com.example.chatbar.ui.kit.AppIcons

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.chatbar.data.local.entity.LlmApiAccount
import com.example.chatbar.domain.model.hasChatVisibilityControl
import com.example.chatbar.domain.model.visionProviderLabel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.chatbar.data.local.entity.FormatPromptPosition
import com.example.chatbar.data.local.entity.ModelTemplate
import com.example.chatbar.data.local.entity.ParamValue
import com.example.chatbar.ui.kit.ButtonVariant
import com.example.chatbar.ui.kit.CbButton
import com.example.chatbar.ui.kit.CbChoiceChip
import com.example.chatbar.ui.kit.CbDialog
import com.example.chatbar.ui.kit.CbDivider
import com.example.chatbar.ui.kit.CbField
import com.example.chatbar.ui.kit.CbIcon
import com.example.chatbar.ui.kit.CbIconButton
import com.example.chatbar.ui.kit.CbNumberInput
import com.example.chatbar.ui.kit.CbNumberValueInput
import com.example.chatbar.ui.kit.CbInput
import com.example.chatbar.ui.kit.CbScaffold
import com.example.chatbar.ui.kit.CbSelect
import com.example.chatbar.ui.kit.CbSurface
import com.example.chatbar.ui.kit.CbSwitch
import com.example.chatbar.ui.kit.CbText
import com.example.chatbar.ui.kit.CbTopBar
import com.example.chatbar.ui.kit.ChatBarTheme

@Composable
fun ModelEditScreen(
    modelId: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ModelEditViewModel = viewModel(key = modelId, factory = ModelEditViewModelFactory(modelId))
) {
    val multimodalModels by viewModel.availableMultimodalModels.collectAsState()
    val apiAccounts by viewModel.apiAccounts.collectAsState()
    val originalModel by viewModel.modelConfig.collectAsState()
    var showAddParam by remember { mutableStateOf(false) }
    var visionSetup by remember { mutableStateOf<VisionSetup?>(null) }
    val canSave = !viewModel.isSaving && viewModel.displayName.isNotBlank() && viewModel.baseUrl.isNotBlank() &&
        viewModel.modelName.isNotBlank()
    val context = LocalContext.current
    var lastBackPressAt by remember { mutableStateOf(0L) }

    BackHandler {
        if (viewModel.isSaving) return@BackHandler
        val now = System.currentTimeMillis()
        if (now - lastBackPressAt <= 2000L) {
            onBack()
        } else {
            lastBackPressAt = now
            Toast.makeText(context, "再按一次退出编辑（不会保存修改）", Toast.LENGTH_SHORT).show()
        }
    }

    CbScaffold(
        modifier = modifier,
        topBar = {
            CbTopBar(
                title = if (modelId == null) "添加模型" else "编辑模型",
                statusBarInset = true,
                navigation = { CbIconButton(AppIcons.ArrowBack, "返回", onBack, enabled = !viewModel.isSaving) },
                actions = {
                    CbIconButton(
                        AppIcons.Save,
                        "保存",
                        { viewModel.saveModelConfig(onBack) },
                        enabled = canSave,
                        tint = ChatBarTheme.colors.primary
                    )
                }
            )
        }
    ) { bottomInset ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ChatBarTheme.colors.background)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SectionTitle("核心配置")
            CbField("显示名称") {
                CbInput(viewModel.displayName, { viewModel.displayName = it }, placeholder = "例如：ChatGPT-4o")
            }
            CbField("OpenAI 兼容接口预设") {
                CbSelect(
                    value = viewModel.templateType,
                    options = ModelTemplate.entries.toList(),
                    optionLabel = { it.name },
                    onValueChange = viewModel::applyTemplateDefaults,
                    placeholder = "选择接口预设"
                )
            }
            val accountOptions = listOf(LlmAccountOption(null)) + apiAccounts.map { LlmAccountOption(it) }
            val boundAccount = apiAccounts.firstOrNull { it.id == viewModel.llmAccountId }
            CbField("对话 API 账户", description = "在管理 → 设置 → 模型与连接中添加账户，同一账户可用于多个模型。") {
                CbSelect(
                    value = accountOptions.firstOrNull { it.account?.id == viewModel.llmAccountId },
                    options = accountOptions,
                    optionLabel = { it.account?.let { account -> "${account.displayName} · ${account.baseUrl}" } ?: "未绑定账户" },
                    onValueChange = { viewModel.selectLlmAccount(it.account) },
                    placeholder = if (viewModel.llmAccountId == null) "选择账户" else "当前账户不可用，请重新选择",
                    enabled = !viewModel.isSaving
                )
            }
            if (viewModel.llmAccountId != null) {
                CbField("Base URL") { CbText(boundAccount?.baseUrl ?: viewModel.baseUrl) }
            } else {
                CbField("Base URL") {
                    CbInput(viewModel.baseUrl, { viewModel.baseUrl = it }, placeholder = "https://api.openai.com/v1")
                }
                val keyHelp = if (originalModel?.requiresExplicitApiKey == true) {
                    "请绑定账户或填写此接口的 Key。"
                } else {
                    "硅基流动官方接口可留空使用默认 Key。启用明文 HTTP 后，本地 HTTP 留空表示无需鉴权。"
                }
                CbField("API Key", description = keyHelp) {
                    CbInput(viewModel.apiKey, { viewModel.apiKey = it }, placeholder = "填写此接口的 Key", secure = true)
                }
            }
            CbField("模型标识") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    CbInput(
                        viewModel.modelName, { viewModel.modelName = it },
                        modifier = Modifier.weight(1f), placeholder = "gpt-4o-mini"
                    )
                    if (viewModel.discoveredModelIds.isNotEmpty()) {
                        CbIconButton(
                            AppIcons.Refresh, "刷新可用模型", viewModel::fetchAvailableModels,
                            modifier = Modifier.size(48.dp), enabled = !viewModel.isDiscoveringModels
                        )
                    }
                    CbIconButton(
                        AppIcons.Search,
                        if (viewModel.discoveredModelIds.isEmpty()) "获取并搜索模型" else "搜索并选择模型",
                        viewModel::openModelPicker,
                        modifier = Modifier.size(48.dp), enabled = viewModel.baseUrl.isNotBlank()
                    )
                }
            }
            CbText(
                "从服务商的 OpenAI 兼容接口获取模型标识；也可手动填写。列表可能包含不支持聊天的模型，保存后请测试连接。",
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
            viewModel.modelDiscoveryError?.let {
                CbText(it, color = ChatBarTheme.colors.destructive, style = ChatBarTheme.typography.caption)
            }
            CbField(
                label = "格式提示词位置",
                description = "控制每轮格式与长度要求放在聊天历史前、用户输入前或两处。"
            ) {
                CbSelect(
                    value = viewModel.formatPromptPosition,
                    options = FormatPromptPosition.entries.toList(),
                    optionLabel = ::formatPromptPositionLabel,
                    onValueChange = { viewModel.formatPromptPosition = it },
                    placeholder = "选择格式提示词位置"
                )
            }

            CbDivider()
            SectionTitle("多模态")
            if (viewModel.isMultimodal || originalModel?.hasChatVisibilityControl() == true) {
                SettingRow(
                    title = "加入对话模型列表",
                    description = "开启后可在对话列表中选择。已经绑定此模型的会话和默认设置继续使用它。",
                    checked = viewModel.selectableForChat,
                    onCheckedChange = { viewModel.selectableForChat = it }
                )
            }
            SettingRow(
                title = "多模态模型",
                description = "开启后，模型可以直接接收并识别用户图片。",
                checked = viewModel.isMultimodal,
                onCheckedChange = { viewModel.isMultimodal = it }
            )
            if (!viewModel.isMultimodal) {
                val configured = (listOfNotNull(viewModel.stagedVisionModel) + multimodalModels)
                    .groupBy { "${it.displayName} · ${visionProviderLabel(it.baseUrl)}" }
                    .flatMap { (label, models) ->
                        models.mapIndexed { index, model ->
                            VisionOption(model.id, if (models.size == 1) label else "$label · 连接 ${index + 1}")
                        }
                    }
                val options = listOf(
                    VisionOption(null, "不关联视觉模型"),
                    VisionOption(null, "从当前接口添加…", VisionSetup.Current),
                    VisionOption(null, "新增其他接口…", VisionSetup.Other)
                ) + configured
                CbField("图片解析视觉模型", description = "文本模型收到图片时，先由此模型生成描述。") {
                    CbSelect(
                        value = options.firstOrNull { it.setup == null && it.id == viewModel.visionModelId },
                        options = options,
                        optionLabel = { it.label },
                        onValueChange = { option ->
                            if (option.setup != null) visionSetup = option.setup else viewModel.selectVisionModel(option.id)
                        },
                        placeholder = "选择视觉模型",
                        enabled = !viewModel.isSaving
                    )
                }
            }
            viewModel.saveError?.let { error -> CbText(error, color = ChatBarTheme.colors.destructive) }

            CbDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("常用参数")
                CbButton("手动添加", { showAddParam = true }, variant = ButtonVariant.Ghost)
            }
            PresetGrid(viewModel.customParamsMap.keys) { preset ->
                viewModel.customParamsMap[preset.key] = preset.defaultValue
            }
            CbText("已启用参数", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.label)
            viewModel.customParamsMap.toList().forEach { (key, value) ->
                androidx.compose.runtime.key(key) {
                    ParameterRow(key, value, { viewModel.customParamsMap[key] = it }) {
                        viewModel.customParamsMap.remove(key)
                    }
                }
            }
            Spacer(Modifier.height(bottomInset))
        }
    }

    visionSetup?.let { setup ->
        VisionModelSetupDialog(
            currentBaseUrl = viewModel.baseUrl.takeIf { setup == VisionSetup.Current },
            currentApiKey = viewModel.apiKey.takeIf { setup == VisionSetup.Current }.orEmpty(),
            currentAccountId = viewModel.llmAccountId.takeIf { setup == VisionSetup.Current },
            apiAccounts = apiAccounts,
            onDismiss = { visionSetup = null },
            onSelect = { model ->
                viewModel.stageVisionModel(model)
                visionSetup = null
            }
        )
    }

    if (viewModel.showModelPicker) {
        ModelPickerDialog(
            modelIds = viewModel.discoveredModelIds,
            selectedId = viewModel.modelName,
            loading = viewModel.isDiscoveringModels,
            error = viewModel.modelDiscoveryError,
            onRefresh = viewModel::fetchAvailableModels,
            onSelect = viewModel::selectDiscoveredModel,
            onDismiss = { viewModel.showModelPicker = false }
        )
    }

    if (showAddParam) {
        AddParameterDialog(
            onDismiss = { showAddParam = false },
            onAdd = { key, value ->
                viewModel.customParamsMap[key] = value
                showAddParam = false
            }
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    CbText(text, color = ChatBarTheme.colors.primary, style = ChatBarTheme.typography.heading)
}

private fun formatPromptPositionLabel(position: FormatPromptPosition): String = when (position) {
    FormatPromptPosition.START -> "格式放最前"
    FormatPromptPosition.END -> "格式放最后"
    FormatPromptPosition.BOTH -> "前后都放"
}

@Composable
private fun SettingRow(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            CbText(title)
            CbText(description, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
        }
        CbSwitch(checked, onCheckedChange)
    }
}

@Composable
private fun ParameterRow(
    key: String,
    value: ParamValue,
    onValueChange: (ParamValue) -> Unit,
    onDelete: () -> Unit
) {
    CbSurface(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CbText(key, style = ChatBarTheme.typography.heading)
                CbText(paramTypeLabel(value), color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            }
            when (value) {
                is ParamValue.BooleanValue -> CbSwitch(value.value, { onValueChange(ParamValue.BooleanValue(it)) })
                is ParamValue.NumberValue -> {
                    CbNumberValueInput(
                        value = value.value.toString(),
                        onValueChange = { onValueChange(ParamValue.NumberValue(it.toDouble())) },
                        modifier = Modifier.width(104.dp),
                        decimal = true,
                        signed = true,
                        isValid = { it.toDoubleOrNull()?.isFinite() == true }
                    )
                }
                is ParamValue.StringValue -> {
                    CbInput(
                        value = value.value,
                        onValueChange = { onValueChange(ParamValue.StringValue(it)) },
                        modifier = Modifier.width(124.dp)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            CbIconButton(AppIcons.Delete, "删除", onDelete, tint = ChatBarTheme.colors.destructive)
        }
    }
}

@Composable
private fun AddParameterDialog(onDismiss: () -> Unit, onAdd: (String, ParamValue) -> Unit) {
    var key by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(ParamType.Number) }
    var rawValue by remember { mutableStateOf("") }
    CbDialog(
        onDismissRequest = onDismiss,
        title = "手动添加参数",
        dismiss = { CbButton("取消", onDismiss, variant = ButtonVariant.Ghost) },
        confirm = {
            CbButton("添加", {
                val value = when (type) {
                    ParamType.Number -> ParamValue.NumberValue(rawValue.toDoubleOrNull() ?: 0.0)
                    ParamType.Boolean -> ParamValue.BooleanValue(rawValue.lowercase().toBooleanStrictOrNull() ?: false)
                    ParamType.String -> ParamValue.StringValue(rawValue)
                }
                onAdd(key, value)
            }, enabled = key.isNotBlank())
        }
    ) {
        CbField("参数 Key") { CbInput(key, { key = it }, placeholder = "temperature") }
        Spacer(Modifier.size(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ParamType.entries.forEach { option ->
                CbChoiceChip(option.label, type == option, { type = option })
            }
        }
        Spacer(Modifier.size(12.dp))
        CbField("参数初始值") {
            if (type == ParamType.Number) {
                CbNumberInput(rawValue, { rawValue = it }, placeholder = "0.8", decimal = true, signed = true)
            } else {
                CbInput(rawValue, { rawValue = it }, placeholder = "true / text")
            }
        }
    }
}

@Composable
private fun PresetGrid(existingKeys: Set<String>, onAdd: (CommonParamPreset) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        commonParamPresets.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { preset ->
                    val enabled = preset.key !in existingKeys
                    CbSurface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = enabled) { onAdd(preset) },
                        color = if (enabled) ChatBarTheme.colors.card else ChatBarTheme.colors.muted,
                        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            CbText(preset.title, style = ChatBarTheme.typography.heading)
                            CbText(preset.key, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
                            CbText(preset.description, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
                            CbText(if (enabled) "点按添加 · ${preset.preview}" else "已添加", color = if (enabled) ChatBarTheme.colors.primary else ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private enum class VisionSetup { Current, Other }
private data class VisionOption(val id: String?, val label: String, val setup: VisionSetup? = null)
private data class LlmAccountOption(val account: LlmApiAccount?)
private enum class ParamType(val label: String) { Number("数字"), Boolean("布尔"), String("文本") }
private data class CommonParamPreset(
    val key: String,
    val title: String,
    val description: String,
    val defaultValue: ParamValue,
    val preview: String
)

private val commonParamPresets = listOf(
    CommonParamPreset(
        "max_tokens",
        "最大输出",
        "限制输出 token 数；主对话不再自动计算上限。",
        ParamValue.NumberValue(1500.0),
        "1500"
    ),
    CommonParamPreset("temperature", "随机性", "越高越发散，越低越稳定。", ParamValue.NumberValue(1.0), "1"),
    CommonParamPreset("enable_thinking", "启用思考", "为支持的模型开启思考模式。", ParamValue.BooleanValue(true), "true"),
    CommonParamPreset("thinking_budget", "思考预算", "限制思考 token 预算。", ParamValue.NumberValue(1024.0), "1024"),
    CommonParamPreset("reasoning_effort", "思考强度", "设置支持此参数的模型的思考强度。", ParamValue.StringValue("low"), "low"),
    CommonParamPreset("frequency_penalty", "减少重复", "降低重复用词和复述。", ParamValue.NumberValue(0.2), "0.2")
)

private fun paramTypeLabel(value: ParamValue): String = when (value) {
    is ParamValue.NumberValue -> "数字"
    is ParamValue.BooleanValue -> "布尔"
    is ParamValue.StringValue -> "文本"
}
