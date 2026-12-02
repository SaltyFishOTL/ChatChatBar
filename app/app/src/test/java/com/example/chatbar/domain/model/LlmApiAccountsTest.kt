package com.example.chatbar.domain.model

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.AppSettings
import com.example.chatbar.data.local.entity.EmbeddingConfig
import com.example.chatbar.data.local.entity.LlmApiConnection
import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.PresetChatModel
import com.example.chatbar.data.local.entity.PresetModelCatalog
import com.example.chatbar.data.repository.LlmApiAccountRepository
import com.example.chatbar.data.repository.ModelRepository
import com.example.chatbar.data.repository.SettingsRepository
import com.example.chatbar.data.security.LlmApiAccountVault
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LlmApiAccountsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `old inline keys and the SiliconFlow default migrate without changing model identity`() = runTest {
        val data = Fixture(temp.newFolder())
        val pro = model("pro", "https://llm.example/v1", "synthetic-pro").copy(visionModelId = "flash")
        val flash = model("flash", "https://llm.example/v1", "synthetic-flash").copy(isMultimodal = true)
        val anonymous = model("anonymous", "http://localhost:33710/v1", "")
        val foreign = model("foreign", "https://different.example/v1", "")
        val bundled = model("bundled", SILICON_FLOW_LLM_ENDPOINT, "")
        listOf(pro, flash, anonymous, foreign, bundled).forEach { data.writeModel(it) }
        data.writeSettings(AppSettings(defaultModelId = "pro", siliconFlowApiKey = "synthetic-silicon",
            allowCleartextModelApi = true))
        val first = data.open()
        val configuration = first.resolver.configuration()
        val storedPro = first.models.getModel("pro")!!
        val storedFlash = first.models.getModel("flash")!!
        assertEquals("pro", configuration.defaultChatModel?.id)
        assertEquals("flash", storedPro.visionModelId)
        assertTrue(storedPro.llmAccountId != null)
        assertNotEquals(storedPro.llmAccountId, storedFlash.llmAccountId)
        assertEquals("", data.readModel("pro")!!.apiKey)
        assertEquals("", data.readSettings()!!.siliconFlowApiKey)
        assertEquals("synthetic-pro", configuration.defaultChatModel?.apiKey)
        assertEquals("synthetic-flash", first.resolver.auxiliaryChatModel("flash")?.apiKey)
        assertEquals("synthetic-silicon", first.resolver.auxiliaryChatModel("bundled")?.apiKey)
        assertEquals("synthetic-silicon", configuration.embeddingModel?.apiKey)
        assertEquals("", first.resolver.auxiliaryChatModel(anonymous.id)?.apiKey)
        assertNull(first.models.getModel(anonymous.id)?.llmAccountId)
        assertEquals("synthetic-silicon", first.resolver.auxiliaryChatModel(foreign.id)?.apiKey)
        val migratedForeign = first.models.getModel(foreign.id)!!
        assertEquals(foreign.baseUrl, first.accounts.connection(migratedForeign.llmAccountId!!)?.account?.baseUrl)
        assertNotEquals(data.readSettings()!!.siliconFlowLlmAccountId, migratedForeign.llmAccountId)
        val newlySaved = model("new-provider", "https://new.example/v1", "")
        first.models.saveModel(newlySaved)
        assertEquals("", first.resolver.auxiliaryChatModel(newlySaved.id)?.apiKey)
        val reopened = data.open()
        assertEquals(first.accounts.accounts.value, reopened.accounts.accounts.value)
        assertEquals(storedPro, reopened.models.getModel("pro"))
        assertEquals(migratedForeign, reopened.models.getModel(foreign.id))
    }

    @Test fun `failed inherited key migration keeps the source until it can be scoped`() = runTest {
        val data = Fixture(temp.newFolder())
        val legacy = model("old-provider", "https://old.example/v1", "")
        data.writeModel(legacy)
        data.writeSettings(AppSettings(siliconFlowApiKey = "synthetic-old-default"))
        data.vault.readUnavailable = true
        val instance = data.open()
        assertTrue(instance.models.llmMigrationPending.value)
        assertEquals("synthetic-old-default", data.readSettings()?.siliconFlowApiKey)
        val added = model("new-provider", "https://new.example/v1", "")
        instance.models.saveModel(added)
        data.vault.readUnavailable = false
        instance.models.retryLlmKeyMigration()
        instance.settings.retrySiliconFlowKeyMigration()
        assertEquals("synthetic-old-default", instance.resolver.auxiliaryChatModel(legacy.id)?.apiKey)
        assertEquals("", instance.resolver.auxiliaryChatModel(added.id)?.apiKey)
        assertEquals("", data.readSettings()?.siliconFlowApiKey)
    }

    @Test fun `readback failure leaves old plaintext source untouched and retry adopts the same account`() = runTest {
        val data = Fixture(temp.newFolder())
        val old = model("legacy", "https://llm.example/v1", "synthetic-old")
        data.writeModel(old)
        data.vault.failNextReadAfterWrite = true
        val interrupted = data.open()
        assertEquals(old, interrupted.models.getModel("legacy"))
        assertTrue(interrupted.models.llmMigrationPending.value)
        val writtenAccount = data.vault.saved.single().account
        assertEquals(old, data.readModel("legacy"))

        val restarted = data.open()
        val migrated = restarted.models.getModel("legacy")!!
        assertEquals(writtenAccount.id, migrated.llmAccountId)
        assertEquals("", migrated.apiKey)
        assertEquals(listOf(writtenAccount), restarted.accounts.accounts.value)
        assertEquals("synthetic-old", restarted.resolver.auxiliaryChatModel("legacy")?.apiKey)
    }

    @Test fun `failed key vault leaves old defaults usable and refuses a new plaintext write`() = runTest {
        val data = Fixture(temp.newFolder())
        data.writeSettings(AppSettings(siliconFlowApiKey = "synthetic-legacy-default"))
        data.vault.readUnavailable = true
        val instance = data.open()
        assertTrue(instance.settings.siliconFlowMigrationPending.value)
        instance.settings.updateAppSettings { it.copy(defaultContextWindowSize = 45) }
        assertEquals(45, data.readSettings()!!.defaultContextWindowSize)
        assertEquals("synthetic-legacy-default", data.readSettings()!!.siliconFlowApiKey)
        assertTrue(runCatching { instance.settings.setSiliconFlowApiKey("synthetic-new-default") }.isFailure)
        assertEquals("synthetic-legacy-default", data.readSettings()!!.siliconFlowApiKey)
        data.vault.readUnavailable = false
        instance.settings.retrySiliconFlowKeyMigration()
        assertEquals("", data.readSettings()!!.siliconFlowApiKey)
        assertEquals("synthetic-legacy-default", instance.resolver.effectivePresetApiKey(instance.settings.getAppSettings()))
        assertFalse(instance.settings.siliconFlowMigrationPending.value)
    }

    @Test fun `another device's backup cannot attach identical legacy slots to local keys`() = runTest {
        val firstDevice = Fixture(temp.newFolder())
        val otherDevice = Fixture(temp.newFolder())
        for ((fixture, key) in listOf(firstDevice to "synthetic-local", otherDevice to "synthetic-remote")) {
            fixture.writeModel(model("same-model-id", SILICON_FLOW_LLM_ENDPOINT, key))
            fixture.writeModel(model("bundled", SILICON_FLOW_LLM_ENDPOINT, ""))
            fixture.writeSettings(AppSettings(defaultModelId = "same-model-id", siliconFlowApiKey = "$key-global"))
            fixture.open()
        }
        val localModel = firstDevice.readModel("same-model-id")!!
        val remoteModel = otherDevice.readModel("same-model-id")!!
        val localSettings = firstDevice.readSettings()!!
        val remoteSettings = otherDevice.readSettings()!!
        assertNotEquals(localModel.llmAccountId, remoteModel.llmAccountId)
        assertNotEquals(localSettings.siliconFlowLlmAccountId, remoteSettings.siliconFlowLlmAccountId)
        assertEquals("", remoteModel.apiKey)
        assertEquals("", remoteSettings.siliconFlowApiKey)

        firstDevice.writeModel(remoteModel)
        firstDevice.writeSettings(remoteSettings)
        val restored = firstDevice.open()
        assertEquals("", restored.resolver.auxiliaryChatModel("same-model-id")?.apiKey)
        assertEquals("", restored.resolver.auxiliaryChatModel("same-model-id")?.baseUrl)
        assertEquals("", restored.resolver.auxiliaryChatModel("bundled")?.apiKey)
        assertEquals("", restored.resolver.effectivePresetApiKey(restored.settings.getAppSettings()))
        assertNull(restored.resolver.embeddingModel())
        assertEquals("synthetic-local", restored.accounts.connection(localModel.llmAccountId!!)?.apiKey)
        assertEquals("synthetic-local-global", restored.accounts.connection(localSettings.siliconFlowLlmAccountId!!)?.apiKey)
    }

    @Test fun `restoring preset does not redirect a model already bound to a named account`() = runTest {
        val data = Fixture(temp.newFolder())
        val instance = data.open()
        val account = instance.accounts.create("Shared", "https://llm.example/v1", "synthetic-own")
        val bound = model("existing", account.baseUrl, "").copy(
            sourcePresetKey = "preset", llmAccountId = account.id, visionModelId = "explicit-vision"
        )
        instance.models.saveModel(bound)
        val presets = PresetModelCatalog(chatModels = listOf(PresetChatModel("preset", "Default", "preset-model")))
        val restored = instance.models.restorePresetChatModels(presets, 1).single()
        assertEquals(bound.id, restored.id)
        assertEquals(account.id, restored.llmAccountId)
        assertEquals(account.baseUrl, restored.baseUrl)
        assertEquals("preset-model", restored.modelName)
        assertNull(restored.visionModelId)
        assertEquals(restored, data.readModel(bound.id))
        assertEquals("synthetic-own", instance.resolver.auxiliaryChatModel(bound.id)?.apiKey)
    }

    @Test fun `SiliconFlow credential never authenticates third party vector endpoints`() = runTest {
        val data = Fixture(temp.newFolder())
        data.writeSettings(AppSettings(siliconFlowApiKey = "synthetic-silicon", allowCleartextModelApi = true))
        val instance = data.open()
        val bundled = instance.models.getEmbeddingModel()!!
        instance.models.saveEmbeddingModel(bundled.copy(baseUrl = "https://vectors.example/v1"))
        assertNull(instance.resolver.embeddingModel())
        instance.models.saveEmbeddingModel(bundled.copy(baseUrl = "https://vectors.example/v1", apiKey = "synthetic-vectors"))
        assertEquals("synthetic-vectors", instance.resolver.embeddingModel()?.apiKey)
        instance.models.saveEmbeddingModel(bundled.copy(baseUrl = "http://localhost:4567/v1"))
        assertEquals("", instance.resolver.embeddingModel()?.apiKey)
    }

    @Test fun `a preexisting vector endpoint keeps its inherited key scoped through migration and restart`() = runTest {
        val data = Fixture(temp.newFolder())
        val old = EmbeddingConfig("default", "Vectors", "https://vectors.example/v1", "", "legacy-embedding", 16)
        data.writeEmbedding(old)
        data.writeSettings(AppSettings(siliconFlowApiKey = "synthetic-old-vector-default"))
        data.vault.readUnavailable = true
        val instance = data.open()
        assertEquals(old, instance.models.getEmbeddingModel())
        assertTrue(instance.models.llmMigrationPending.value)
        assertEquals("synthetic-old-vector-default", data.readSettings()?.siliconFlowApiKey)

        data.vault.readUnavailable = false
        instance.models.retryLlmKeyMigration()
        instance.settings.retrySiliconFlowKeyMigration()
        val stored = instance.models.getEmbeddingModel()!!
        val id = stored.llmAccountId!!
        assertEquals("", stored.apiKey)
        assertEquals("", data.readSettings()?.siliconFlowApiKey)
        assertNotEquals(data.readSettings()?.siliconFlowLlmAccountId, id)
        assertEquals(old.baseUrl, instance.accounts.connection(id)?.account?.baseUrl)
        val reopened = data.open()
        val resolved = reopened.resolver.embeddingModel()!!
        assertEquals(old.id, resolved.id)
        assertEquals(old.baseUrl, resolved.baseUrl)
        assertEquals("synthetic-old-vector-default", resolved.apiKey)
        assertTrue(runCatching { reopened.settings.removeLlmApiAccount(id, reopened.models) }.isFailure)
        reopened.models.saveEmbeddingModel(stored.copy(baseUrl = "https://new-vectors.example/v1"))
        assertNull(reopened.resolver.embeddingModel())
    }

    @Test fun `restoring presets keeps the legacy endpoint and only key when migration cannot start`() = runTest {
        val data = Fixture(temp.newFolder())
        val legacy = model("existing", "https://custom.example/v1", "synthetic-only-key").copy(sourcePresetKey = "preset")
        data.writeModel(legacy)
        data.vault.readUnavailable = true
        val instance = data.open()
        val catalog = PresetModelCatalog(chatModels = listOf(PresetChatModel("preset", "Preset", "preset-model")))
        assertTrue(instance.models.llmMigrationPending.value)
        val restored = instance.models.restorePresetChatModels(catalog, 1).single()
        assertEquals(legacy.id, restored.id)
        assertEquals(legacy.baseUrl, restored.baseUrl)
        assertEquals(legacy.apiKey, restored.apiKey)
        assertEquals("preset-model", restored.modelName)
        assertEquals(restored, data.readModel(legacy.id))
        data.vault.readUnavailable = false
        instance.models.retryLlmKeyMigration()
        assertEquals("", data.readModel(legacy.id)?.apiKey)
        assertEquals("synthetic-only-key", instance.resolver.auxiliaryChatModel(legacy.id)?.apiKey)
    }

    @Test fun `two named keys can share an endpoint while models link by stable ID`() = runTest {
        val data = Fixture(temp.newFolder())
        val instance = data.open()
        val first = instance.accounts.create("Shared", "https://llm.example/v1/", "synthetic-shared")
        val second = instance.accounts.create("Spare", "https://llm.example/v1", "synthetic-spare")
        val pro = model("pro", "https://llm.example/v1", "").copy(visionModelId = "flash", llmAccountId = first.id)
        val flash = model("flash", "https://llm.example/v1", "").copy(
            isMultimodal = true, llmAccountId = first.id, selectableForChat = false
        )
        instance.models.saveModel(pro)
        instance.models.saveModel(flash)
        instance.settings.updateAppSettings { it.copy(defaultModelId = pro.id) }
        instance.accounts.update(first.id, "Renamed", "synthetic-rotated")
        assertEquals(first.id, instance.models.getModel(pro.id)?.llmAccountId)
        assertEquals(first.id, instance.models.getModel(flash.id)?.llmAccountId)
        val configuration = instance.resolver.configuration()
        assertEquals(pro.id, configuration.defaultChatModel?.id)
        assertEquals("synthetic-rotated", configuration.defaultChatModel?.apiKey)
        assertEquals("synthetic-rotated", instance.resolver.auxiliaryChatModel(flash.id)?.apiKey)
        assertEquals(first.baseUrl, configuration.defaultChatModel?.baseUrl)
        assertEquals("synthetic-spare", instance.accounts.connection(second.id)?.apiKey)
        assertTrue(runCatching { instance.settings.removeLlmApiAccount(first.id, instance.models) }.isFailure)
        assertEquals("", data.readModel(pro.id)?.apiKey)
        assertEquals("", data.readModel(flash.id)?.apiKey)
        instance.settings.removeLlmApiAccount(second.id, instance.models)
        assertNull(instance.accounts.connection(second.id))
    }

    @Test fun `a missing or mismatched restored binding never returns the default key or another model`() = runTest {
        val data = Fixture(temp.newFolder())
        val original = data.open()
        val account = original.accounts.create("Local", "https://llm.example/v1", "synthetic-local")
        val default = model("wrong", "https://different.example/v1", "").copy(llmAccountId = account.id)
        data.writeModel(default)
        data.writeSettings(AppSettings(defaultModelId = "wrong", siliconFlowApiKey = "synthetic-default"))
        val restored = data.open()
        val resolved = restored.resolver.configuration().defaultChatModel
        assertEquals("wrong", resolved?.id)
        assertEquals("", resolved?.apiKey)
        assertEquals("", resolved?.baseUrl)
        assertFalse(restored.resolver.status("wrong", restored.settings.getAppSettings()).isUsable)
        assertTrue(restored.resolver.effectivePresetApiKey(restored.settings.getAppSettings()).isNotBlank())
    }

    @Test fun `linked named vision and model discovery resolve the same scoped credential`() = runTest {
        val data = Fixture(temp.newFolder())
        val external = model("old-gateway", "https://gateway.example/v1", "")
        data.writeModel(external)
        data.writeSettings(AppSettings(siliconFlowApiKey = "synthetic-default"))
        val instance = data.open()
        val settings = instance.settings.getAppSettings()
        val migrated = instance.models.getModel(external.id)!!
        val resolved = instance.resolver.resolveChatConnection(migrated, settings)
        assertEquals(instance.resolver.auxiliaryChatModel(external.id), resolved)
        assertEquals("synthetic-default", resolved.apiKey)
        assertEquals(external.baseUrl, resolved.baseUrl)

        val account = instance.accounts.create("Vision", "https://vision.example/v1/", "synthetic-vision")
        val visual = model("flash", account.baseUrl, "").copy(
            isMultimodal = true, selectableForChat = false, requiresExplicitApiKey = true, llmAccountId = account.id
        )
        val owner = migrated.copy(visionModelId = visual.id)
        instance.models.saveModelWithVision(owner, visual)
        assertEquals("", data.readModel(visual.id)?.apiKey)
        val reopened = data.open()
        val vision = reopened.resolver.boundVisionModel(reopened.models.getModel(owner.id)?.visionModelId, settings)
        assertEquals(account.baseUrl, vision?.baseUrl)
        assertEquals(account.id, vision?.llmAccountId)
        assertEquals("synthetic-vision", vision?.apiKey)
        assertEquals(vision, reopened.resolver.resolveChatConnection(reopened.models.getModel(visual.id)!!, settings))
        assertFalse(reopened.resolver.availableChatModels(settings).any { it.id == visual.id })

        val editedToAnotherEndpoint = visual.copy(baseUrl = "https://other.example/v1")
        assertEquals("", instance.resolver.resolveChatConnection(editedToAnotherEndpoint, settings).apiKey)
        val unboundVisual = visual.copy(baseUrl = SILICON_FLOW_LLM_ENDPOINT, llmAccountId = null)
        assertEquals("", instance.resolver.resolveChatConnection(unboundVisual, settings).apiKey)
        assertEquals("synthetic-default", instance.resolver.resolveChatConnection(
            unboundVisual.copy(requiresExplicitApiKey = false), settings
        ).apiKey)
    }

    private class Fixture(directory: File) {
        private val context = object : ContextWrapper(null) {
            override fun getFilesDir(): File = directory
        }
        private val storage = JsonFileStorage(context)
        val vault = FakeVault()

        suspend fun writeModel(model: ModelConfig) =
            storage.saveEntity("model_configs", model.id, model, ModelConfig.serializer())
        suspend fun readModel(id: String) = storage.loadEntity("model_configs", id, ModelConfig.serializer())
        suspend fun writeSettings(settings: AppSettings) =
            storage.saveSingleton("app_settings", settings, AppSettings.serializer())
        suspend fun readSettings() = storage.loadSingleton("app_settings", AppSettings.serializer())
        suspend fun writeEmbedding(config: EmbeddingConfig) =
            storage.saveEntity("embedding_model_config", "default", config, EmbeddingConfig.serializer())

        suspend fun open(): Instance {
            val accounts = LlmApiAccountRepository(vault)
            val models = ModelRepository(storage, accounts)
            val settings = SettingsRepository(storage, accounts) { models.canMoveLegacyDefaultKey }
            models.initialize()
            if (models.getEmbeddingModel() == null) {
                models.saveEmbeddingModel(EmbeddingConfig(
                    id = "embedding", displayName = "Embedding", baseUrl = SILICON_FLOW_LLM_ENDPOINT,
                    apiKey = "", modelName = "embedding-model", dimensions = 8
                ))
            }
            settings.initialize()
            val resolver = EffectiveModelResolver(models, settings, PresetModelCatalogService(
                context, Json { ignoreUnknownKeys = true }
            ), accounts)
            return Instance(accounts, models, settings, resolver)
        }
    }

    private data class Instance(
        val accounts: LlmApiAccountRepository,
        val models: ModelRepository,
        val settings: SettingsRepository,
        val resolver: EffectiveModelResolver
    )

    private class FakeVault : LlmApiAccountVault {
        var saved = emptyList<LlmApiConnection>()
        var readUnavailable = false
        var failNextReadAfterWrite = false
        private var hasWritten = false

        override fun read(): List<LlmApiConnection> {
            if (readUnavailable) throw IOException("Synthetic read failure")
            if (hasWritten && failNextReadAfterWrite) {
                failNextReadAfterWrite = false
                throw IOException("Synthetic failure after durable storage")
            }
            return saved
        }

        override fun write(connections: List<LlmApiConnection>) {
            saved = connections.toList()
            hasWritten = true
        }
    }

    private fun model(id: String, baseUrl: String, apiKey: String) = ModelConfig(
        id = id, displayName = id, baseUrl = baseUrl, apiKey = apiKey, modelName = id, createdAt = 1L
    )
}
