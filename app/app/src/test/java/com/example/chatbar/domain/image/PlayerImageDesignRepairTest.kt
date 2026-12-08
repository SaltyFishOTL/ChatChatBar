package com.example.chatbar.domain.image

import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.chat.PlayerConfigurationPolicy
import com.example.chatbar.domain.chat.StreamingChatService
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Real designer/parser/repair/identity/serializer, with loopback-only model responses. */
class PlayerImageDesignRepairTest {
    private val card = CharacterCard("card-b", "Synthetic B", createdAt = 1, updatedAt = 1,
        editMode = CharacterEditMode.STRUCTURED, characters = listOf(
            CharacterInfo(id = "bound", name = "Bound", imagePrompt = "green_eyes"),
            CharacterInfo(id = "other", name = "Other", imagePrompt = "brown_hair")))
    private val direct = PlayerImageProfile(positivePrompt = "silver_hair", negativePrompt = "red_eyes")
    private val sameCard = PlayerImageProfile(character = PlayerCharacterReference("card-b", "bound"))
    private val sourceCard = CharacterCard("card-a", "Synthetic A", createdAt = 1, updatedAt = 1,
        characters = listOf(CharacterInfo(id = "bound", name = "Bound", imagePrompt = "violet_eyes")))
    private val crossCard = PlayerImageProfile(character = PlayerCharacterReference(sourceCard.id, "bound"))
    private val visible = """{"baseCaption":"outdoors","playerInScene":true,"characters":[{"caption":"brown_hair, standing","sourceId":"character:other"},{"caption":"walking","sourceId":"player"}]}"""
    private val absent = """{"baseCaption":"outdoors","playerInScene":false,"characters":[{"caption":"brown_hair, standing","sourceId":"character:other"}]}"""
    private val missing = visible.replace("\"playerInScene\":true,", "")
    private val anchor = "SYNTHETIC_ANCHOR_PLAYER_AND_OTHER_AT_WINDOW"

    @Test fun missingPlayerSourceCannotEraseExplicitPresenceDuringRepair() = runBlocking {
        val original = visible.replace(",\"sourceId\":\"player\"", "")
        val removed = visible.replace("\"playerInScene\":true", "\"playerInScene\":false")
            .replace("\"sourceId\":\"player\"", "\"sourceId\":\"new\"")
        withResponses(listOf(original, removed)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size); assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun unknownPlayerSourceCannotEraseExplicitPresenceDuringRepair() = runBlocking {
        val original = visible.replace("\"sourceId\":\"player\"", "\"sourceId\":\"character:unknown\"")
        val removed = visible.replace("\"playerInScene\":true", "\"playerInScene\":false")
            .replace("\"sourceId\":\"player\"", "\"sourceId\":\"new\"")
        withResponses(listOf(original, removed)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size); assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun duplicatePlayerIdsCannotEraseExplicitPresenceDuringRepair() = runBlocking {
        val original = visible.replace("character:other", "player")
        val removed = visible.replace("\"playerInScene\":true", "\"playerInScene\":false")
            .replace("character:other", "new").replace("\"sourceId\":\"player\"", "\"sourceId\":\"new\"")
        withResponses(listOf(original, removed)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size); assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun duplicateKnownNonPlayerIdsCannotEraseExplicitPresenceDuringRepair() = runBlocking {
        val original = visible.replace("\"sourceId\":\"player\"", "\"sourceId\":\"character:other\"")
        val removed = visible.replace("\"playerInScene\":true", "\"playerInScene\":false")
            .replace("\"sourceId\":\"player\"", "\"sourceId\":\"new\"")
        withResponses(listOf(original, removed)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size); assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun duplicatePlayerIdsCannotOverrideExplicitAbsenceDuringRepair() = runBlocking {
        val original = visible.replace("character:other", "player")
            .replace("\"playerInScene\":true", "\"playerInScene\":false")
        withResponses(listOf(original, visible)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size); assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun duplicatePlayerIdsMayBeCorrectedWithoutOverridingExplicitAbsence() = runBlocking {
        val original = visible.replace("character:other", "player")
            .replace("\"playerInScene\":true", "\"playerInScene\":false")
        val repaired = visible.replace("\"playerInScene\":true", "\"playerInScene\":false")
            .replace("character:other", "new").replace("\"sourceId\":\"player\"", "\"sourceId\":\"new\"")
        withResponses(listOf(original, repaired)) { server ->
            val wire = designWire(server, direct)
            assertEquals(listOf("brown_hair, standing", "walking"), captions(wire))
            assertFalse(wire.toString().contains("silver_hair")); assertEquals(2, server.requests.size)
        }
    }

    @Test fun genuineConflictWithAllKnownNonPlayerIdentitiesCanBeRepaired() = runBlocking {
        for (source in listOf("character:other", "new")) {
            val repaired = absent.replace("character:other", source)
            val original = repaired.replace("\"playerInScene\":false", "\"playerInScene\":true")
            withResponses(listOf(original, repaired)) { server ->
                val wire = designWire(server, direct)
                assertEquals(listOf("brown_hair, standing"), captions(wire))
                assertFalse(wire.toString().contains("silver_hair"))
                assertEquals(2, server.requests.size)
            }
        }
    }

    @Test fun rawOverCapacityIsRejectedBeforeRepairEvenWhenOtherFieldCannotDecode() = runBlocking {
        val raw = buildJsonObject {
            putJsonObject("baseCaption") { put("invalid", true) }; put("playerInScene", false)
            putJsonArray("characters") { repeat(NOVEL_AI_MAX_CHARACTER_PROMPTS + 1) {
                addJsonObject { put("caption", "standing"); put("sourceId", "new") }
            } }
        }.toString()
        withResponses(listOf(raw, absent)) { server ->
            val error = runCatching { designWire(server, direct) }.exceptionOrNull()
            assertTrue(error!!.message.orEmpty().contains("上限"))
            assertEquals(1, server.requests.size); assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun exactlyAtCapacityMayFillPlayerIdentityAndKeepAllOtherSlots() = runBlocking {
        val repaired = buildJsonObject {
            put("baseCaption", "outdoors"); put("playerInScene", true)
            putJsonArray("characters") { repeat(NOVEL_AI_MAX_CHARACTER_PROMPTS) { index ->
                addJsonObject { put("caption", "standing"); put("sourceId", if (index == 0) "player" else "new") }
            } }
        }.toString()
        val original = repaired.replace(",\"sourceId\":\"player\"", "")
        withResponses(listOf(original, repaired)) { server ->
            val words = captions(designWire(server, direct))
            assertEquals(NOVEL_AI_MAX_CHARACTER_PROMPTS, words.size)
            assertEquals("silver_hair, standing", words[0]); assertTrue(words.drop(1).all { it == "standing" })
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun legalJsonMissingPresenceGetsOneRepairWithOriginalSceneAndFixedWordsInOnlyPlayerSlot() = runBlocking {
        for (natural in listOf(false, true)) withResponses(listOf(missing, visible)) { server ->
            val wire = designWire(server, direct, natural)
            assertEquals(2, server.requests.size)
            assertTrue(server.requests[1].toString().contains(anchor))
            assertTrue(server.requests[1].toString().contains("playerInScene"))
            assertTrue(server.requests[1].toString().contains("sourceId"))
            assertEquals(listOf("brown_hair, standing", "silver_hair, walking"), captions(wire))
            assertFalse(wire.getValue("input").jsonPrimitive.content.contains("silver_hair"))
            assertFalse(wire.toString().contains("sourceId"))
        }
    }

    @Test fun explicitNullPresenceAlsoGetsOneRepair() = runBlocking {
        withResponses(listOf(visible.replace("\"playerInScene\":true", "\"playerInScene\":null"), visible)) { server ->
            designWire(server, direct)
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun missingSourceIdentityGetsOneRepairWithoutGuessingFromPersonCount() = runBlocking {
        withResponses(listOf(visible.replace(",\"sourceId\":\"player\"", ""), visible)) { server ->
            assertTrue(captions(designWire(server, direct))[1].contains("silver_hair"))
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun stillMissingPresenceStopsAfterOneRepairBeforeRequestSerialization() = runBlocking {
        withResponses(listOf(missing, missing, visible)) { server ->
            val error = runCatching { designWire(server, direct) }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertTrue(error!!.message.orEmpty().contains("玩家是否出场"))
            assertEquals(2, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun syntaxRepairAndIdentityRepairShareOneBudget() = runBlocking {
        withResponses(listOf("not json", missing, visible)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun syntaxRepairRetainsSceneAndAcceptsValidIdentity() = runBlocking {
        withResponses(listOf("not json", visible)) { server ->
            assertTrue(captions(designWire(server, direct))[1].contains("silver_hair"))
            assertEquals(2, server.requests.size)
            assertTrue(server.requests[1].toString().contains(anchor))
        }
    }

    @Test fun sameCardBindingAndGlobalDirectProfileNeedNoRepair() = runBlocking {
        for ((profile, fixed) in listOf(sameCard to "green_eyes", direct to "silver_hair")) {
            withResponses(listOf(visible)) { server ->
                val effective = effectiveProfile(profile, null)
                assertEquals("$fixed, walking", captions(designWire(server, effective))[1])
                assertEquals(1, server.requests.size)
            }
        }
    }

    @Test fun crossCardBindingWithVisiblePlayerFailsAsConfigurationNotRepeatedModelRepair() = runBlocking {
        withResponses(listOf(visible)) { server ->
            val error = runCatching { designWire(server, effectiveProfile(crossCard, null)) }.exceptionOrNull()
            assertTrue(error!!.message.orEmpty().contains("没有可用外貌"))
            assertEquals(1, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun crossCardBindingDoesNotBlockOtherPeopleOrSilentlyImportAnotherCardsWords() = runBlocking {
        assertEquals("violet_eyes", PlayerImageIdentityPolicy.resolve(crossCard, sourceCard, "Player")!!.positivePrompt)
        assertEquals("", PlayerImageIdentityPolicy.resolve(crossCard, card, "Player")!!.positivePrompt)
        withResponses(listOf(absent)) { server ->
            val wire = designWire(server, effectiveProfile(crossCard, null))
            assertEquals(listOf("brown_hair, standing"), captions(wire))
            assertFalse(wire.toString().contains("green_eyes"))
            assertFalse(wire.toString().contains("violet_eyes"))
            assertEquals(1, server.requests.size)
        }
        assertEquals(PlayerCharacterReference("card-a", "bound"), crossCard.character)
    }

    @Test fun crossCardMissingPresenceCanBeRepairedToOtherPeopleOnly() = runBlocking {
        withResponses(listOf(absent.replace("\"playerInScene\":false,", ""), absent)) { server ->
            assertEquals(listOf("brown_hair, standing"), captions(designWire(server, crossCard)))
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun crossCardWithDirectOverrideUsesOnlyDirectWords() = runBlocking {
        withResponses(listOf(visible)) { server ->
            val wire = designWire(server, crossCard.copy(positivePrompt = "silver_hair"))
            assertEquals("silver_hair, walking", captions(wire)[1])
            assertFalse(wire.toString().contains("green_eyes"))
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun explicitNoFixedAppearanceOverridesGlobalAndStillAllowsPlayerViaOriginalDesign() = runBlocking {
        val declined = crossCard.copy(enabled = false)
        assertNull(effectiveProfile(direct, declined))
        withResponses(listOf(missing)) { server ->
            val wire = designWire(server, effectiveProfile(direct, declined))
            assertEquals(2, captions(wire).size)
            assertTrue(captions(wire).last().endsWith("walking"))
            assertFalse(wire.toString().contains("silver_hair"))
            assertEquals(1, server.requests.size)
            assertFalse(server.requests[0].toString().contains("playerInScene"))
        }
        assertEquals(crossCard.character, declined.character)
    }

    @Test fun inheritedProfileRequiresPresenceButLegacyUnsetDoesNot() = runBlocking {
        withResponses(listOf(missing, visible)) { server ->
            designWire(server, effectiveProfile(direct, null))
            assertEquals(2, server.requests.size)
        }
        withResponses(listOf(missing)) { server ->
            designWire(server, effectiveProfile(null, null))
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun validAbsentPlayerAddsNoFixedWordsOrNegativeOrExtraSlot() = runBlocking {
        withResponses(listOf(absent)) { server ->
            val wire = designWire(server, direct)
            assertEquals(1, captions(wire).size)
            assertFalse(wire.toString().contains("silver_hair"))
            assertFalse(wire.toString().contains("red_eyes"))
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun repairedVisiblePlayerWithNoAppearanceStillFailsAndDoesNotDowngrade() = runBlocking {
        withResponses(listOf(missing, visible)) { server ->
            val error = runCatching { designWire(server, crossCard) }.exceptionOrNull()
            assertTrue(error!!.message.orEmpty().contains("没有可用外貌"))
            assertEquals(2, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun unknownOrDuplicateIdentitiesGetOneRepairAndKeepCorrectSlots() = runBlocking {
        for (bad in listOf(visible.replace("character:other", "character:old"),
            visible.replace("character:other", "player"))) withResponses(listOf(bad, visible)) { server ->
            assertEquals(listOf("brown_hair, standing", "silver_hair, walking"), captions(designWire(server, direct)))
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun inconsistentPresenceRepairsWithoutDroppingKnownPersonSlots() = runBlocking {
        withResponses(listOf(visible.replace("\"playerInScene\":true", "\"playerInScene\":false"), visible)) { server ->
            assertEquals(listOf("brown_hair, standing", "silver_hair, walking"), captions(designWire(server, direct)))
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun repairCannotRemoveClearlyPresentPlayerWhileFillingOtherIdentity() = runBlocking {
        val original = visible.replace(",\"sourceId\":\"character:other\"", "")
        withResponses(listOf(original, absent)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun repairCannotAddPlayerToClearlyAbsentScene() = runBlocking {
        val original = absent.replace(",\"sourceId\":\"character:other\"", "")
        withResponses(listOf(original, visible)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun repairCannotRelabelKnownCompanionOrChangeTheirCaption() = runBlocking {
        for (changed in listOf(visible.replace("character:other", "new"), visible.replace("brown_hair", "blond_hair"))) {
            withResponses(listOf(missing, changed)) { server ->
                assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
                assertEquals(2, server.requests.size)
                assertEquals(0, server.serializedImageRequests.get())
            }
        }
    }

    @Test fun repairCannotDropUnidentifiedCompanionEvenWhenPlayerIsKept() = runBlocking {
        val original = visible.replace(",\"sourceId\":\"character:other\"", "")
        val playerOnly = """{"baseCaption":"outdoors","playerInScene":true,"characters":[{"caption":"walking","sourceId":"player"}]}"""
        withResponses(listOf(original, playerOnly)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun blankBaseStillRetainsClearlyPresentPlayerBeforeRepair() = runBlocking {
        val original = visible.replace("\"outdoors\"", "\"\"")
        withResponses(listOf(original, absent)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun blankBaseCanBeFilledWithoutChangingKnownPeople() = runBlocking {
        withResponses(listOf(visible.replace("\"outdoors\"", "\"\""), visible)) { server ->
            assertEquals(listOf("brown_hair, standing", "silver_hair, walking"), captions(designWire(server, direct)))
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun emptyObjectCanStillBeRepairedFromOriginalScene() = runBlocking {
        withResponses(listOf("{}", visible)) { server ->
            assertEquals(listOf("brown_hair, standing", "silver_hair, walking"), captions(designWire(server, direct)))
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun blankBaseWithClearlyEmptyCastCannotGainCompanion() = runBlocking {
        val original = """{"baseCaption":"","playerInScene":false,"characters":[]}"""
        withResponses(listOf(original, absent)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun blankBaseWithClearlyEmptyCastCanKeepEmptyCast() = runBlocking {
        val original = """{"baseCaption":"","playerInScene":false,"characters":[]}"""
        val repaired = """{"baseCaption":"outdoors","playerInScene":false,"characters":[]}"""
        withResponses(listOf(original, repaired)) { server ->
            assertTrue(captions(designWire(server, direct)).isEmpty())
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun unrelatedInvalidFieldCannotHideKnownPlayerFromRepairProtection() = runBlocking {
        val original = visible.replace("\"baseCaption\":\"outdoors\"", "\"baseCaption\":{}")
        withResponses(listOf(original, absent)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(2, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun unrelatedInvalidFieldCanBeFixedWhileKeepingKnownPlayer() = runBlocking {
        val original = visible.replace("\"baseCaption\":\"outdoors\"", "\"baseCaption\":{}")
        withResponses(listOf(original, visible)) { server ->
            assertEquals(listOf("brown_hair, standing", "silver_hair, walking"), captions(designWire(server, direct)))
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun knownXCannotChangeWhenYIsMissingOrInvalid() = runBlocking {
        for (center in listOf("""{"x":0.2}""", """{"x":0.2,"y":null}""", """{"x":0.2,"y":{}}""")) {
            withResponses(listOf(withPlayerCenter(visible,center), withPlayerCenter(visible,"""{"x":0.8,"y":0.7}"""))) { server ->
                assertNotNull(runCatching { designWire(server,direct) }.exceptionOrNull())
                assertEquals(2,server.requests.size)
                assertEquals(0,server.serializedImageRequests.get())
            }
        }
    }

    @Test fun knownYCannotChangeWhenXIsMissingOrInvalid() = runBlocking {
        for (center in listOf("""{"y":0.3}""", """{"x":null,"y":0.3}""", """{"x":{},"y":0.3}""")) {
            withResponses(listOf(withPlayerCenter(visible,center), withPlayerCenter(visible,"""{"x":0.6,"y":0.8}"""))) { server ->
                assertNotNull(runCatching { designWire(server,direct) }.exceptionOrNull())
                assertEquals(2,server.requests.size)
                assertEquals(0,server.serializedImageRequests.get())
            }
        }
    }

    @Test fun unknownYCanBeFilledWithoutLosingKnownXInFinalPayload() = runBlocking {
        for (center in listOf("""{"x":0.2}""", """{"x":0.2,"y":null}""", """{"x":0.2,"y":{}}""")) {
            withResponses(listOf(withPlayerCenter(visible,center), withPlayerCenter(visible,"""{"x":0.2,"y":0.7}"""))) { server ->
                val wire=designWire(server,direct)
                assertEquals(0.2f,playerCenter(wire).getValue("x").jsonPrimitive.float,0f)
                assertEquals(0.7f,playerCenter(wire).getValue("y").jsonPrimitive.float,0f)
                assertEquals(2,server.requests.size)
            }
        }
    }

    @Test fun unknownXCanBeFilledWithoutLosingKnownYInFinalPayload() = runBlocking {
        for (center in listOf("""{"y":0.3}""", """{"x":null,"y":0.3}""", """{"x":{},"y":0.3}""")) {
            withResponses(listOf(withPlayerCenter(visible,center), withPlayerCenter(visible,"""{"x":0.6,"y":0.3}"""))) { server ->
                val wire=designWire(server,direct)
                assertEquals(0.6f,playerCenter(wire).getValue("x").jsonPrimitive.float,0f)
                assertEquals(0.3f,playerCenter(wire).getValue("y").jsonPrimitive.float,0f)
                assertEquals(2,server.requests.size)
            }
        }
    }

    @Test fun equivalentSizeAliasIsAllowedButChangedFrameIsRejected() = runBlocking {
        val original=missing.replace("\"baseCaption\":", "\"sizePreset\":\"normal square\",\"baseCaption\":")
        val same=visible.replace("\"baseCaption\":", "\"sizePreset\":\"SQUARE\",\"baseCaption\":")
        withResponses(listOf(original,same)) { server ->
            designWire(server,direct)
            assertEquals(2,server.requests.size)
        }
        withResponses(listOf(original,same.replace("SQUARE","HORIZONTAL"))) { server ->
            assertNotNull(runCatching { designWire(server,direct) }.exceptionOrNull())
            assertEquals(0,server.serializedImageRequests.get())
        }
    }

    private fun withPlayerCenter(raw:String,center:String) = raw.replace("\"caption\":\"walking\"", "\"caption\":\"walking\",\"center\":$center")
    private fun playerCenter(wire:JsonObject) = wire.getValue("parameters").jsonObject.getValue("v4_prompt").jsonObject
        .getValue("caption").jsonObject.getValue("char_captions").jsonArray[1].jsonObject.getValue("centers").jsonArray.single().jsonObject

    @Test fun stillOverCapacityFailsWithoutTruncationOrThirdAttempt() = runBlocking {
        val raw = buildJsonObject {
            put("baseCaption", "outdoors"); put("playerInScene", false)
            putJsonArray("characters") { repeat(7) { addJsonObject { put("caption", "standing"); put("sourceId", "new") } } }
        }.toString()
        withResponses(listOf(raw, raw, absent)) { server ->
            val error = runCatching { designWire(server, direct) }.exceptionOrNull()
            assertTrue(error!!.message.orEmpty().contains("上限"))
            assertEquals(1, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    @Test fun modelRefusalDoesNotEnterIdentityRepair() = runBlocking {
        withResponses(listOf("SYNTHETIC_REFUSAL", visible)) { server ->
            assertNotNull(runCatching { designWire(server, direct) }.exceptionOrNull())
            assertEquals(1, server.requests.size)
            assertEquals(0, server.serializedImageRequests.get())
        }
    }

    private fun effectiveProfile(global: PlayerImageProfile?, session: PlayerImageProfile?) =
        PlayerConfigurationPolicy.imageProfile(ChatSession(id = "s", characterCardId = card.id, title = "Synthetic", createdAt = 1, updatedAt = 1,
            playerImageProfile = session), PlayerSetting(playerImageProfile = global))

    private suspend fun designWire(server: Responses, profile: PlayerImageProfile?, natural: Boolean = false): JsonObject {
        val research = NovelAiTagResearchService(object : NovelAiTagSearchPlanner {
            override suspend fun decide(taskInput: String, characterPrompts: List<Pair<String, String>>,
                imageBase64s: List<String>, model: ModelConfig, playerName: String?, botName: String,
                onRawText: (String) -> Unit) = NovelAiTagSearchDecisionResult(
                    decision = NovelAiTagSearchDecision(action = "finish", sceneDescription = anchor))
        }, object : NovelAiTagSearchClient {
            override suspend fun search(query: String): NovelAiTagSearchOutcome = error("No tag search expected")
        })
        val model = ModelConfig(id = "mock", displayName = "Synthetic", baseUrl = server.baseUrl,
            apiKey = "synthetic-key", modelName = "mock", createdAt = 1)
        val message = ChatMessage.create("s", MessageRole.ASSISTANT, anchor)
        val plan = withTimeout(10_000) { NovelAiPromptDesigner(
            StreamingChatService(allowCleartextHttp = { true }), research, NovelAiPromptPostProcessor(emptyList())
        ).design(listOf(message), message.id, card, model, playerName = "Synthetic Player",
            targetImageModel = NovelAiImageModel.V5_FULL, naturalLanguageMode = natural,
            playerIdentity = PlayerImageIdentityPolicy.resolve(profile, card, "Synthetic Player")) }
        val body = NovelAiImageService().buildRequestBody(plan, NovelAiImageSizePreset.PORTRAIT.imageSize,
            NovelAiGenerationSettings.legacy(seed = 1, model = NovelAiImageModel.V5_FULL))
        server.serializedImageRequests.incrementAndGet()
        return Json.parseToJsonElement(body).jsonObject.also { server.imageWires += it }
    }

    private fun captions(wire: JsonObject) = wire.getValue("parameters").jsonObject
        .getValue("v4_prompt").jsonObject.getValue("caption").jsonObject.getValue("char_captions").jsonArray
        .map { it.jsonObject.getValue("char_caption").jsonPrimitive.content }

    private suspend fun withResponses(responses: List<String>, block: suspend (Responses) -> Unit) {
        Responses(responses).use { server ->
            try { block(server) } finally {
                System.getProperty("playerDesignEvidenceDir")?.let { directory ->
                    val root = File(directory).apply { mkdirs() }
                    File(root, "trace-${UUID.randomUUID()}.json").writeText(buildJsonObject {
                        put("mockResponses", JsonArray(responses.map(::JsonPrimitive)))
                        put("mockRequests", JsonArray(server.requests.toList()))
                        put("serializedImageRequests", JsonArray(server.imageWires.toList()))
                        put("imageHttpCalls", 0)
                    }.toString())
                }
            }
        }
    }

    private class Responses(private val replies: List<String>) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
        val imageWires = mutableListOf<JsonObject>()
        val serializedImageRequests = AtomicInteger()
        val baseUrl: String get() = "http://127.0.0.1:${server.address.port}/v1"
        init {
            server.createContext("/v1/chat/completions") { exchange ->
                val request = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
                requests.add(request)
                val raw = replies.getOrElse(requests.size - 1) { "unexpected extra repair" }
                val event = buildJsonObject { putJsonArray("choices") { addJsonObject {
                    putJsonObject("delta") {
                        if (raw == "SYNTHETIC_REFUSAL") put("refusal", "Synthetic refusal") else put("content", raw)
                    }; put("finish_reason", "stop")
                } } }
                val bytes = "data: $event\n\ndata: [DONE]\n\n".toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }
        override fun close() { server.stop(0) }
    }
}
