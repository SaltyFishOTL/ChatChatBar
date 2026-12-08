package com.example.chatbar.domain.image

import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.chat.StreamingChatService
import com.example.chatbar.domain.moment.MomentGenerationCheckpoint
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MomentPlayerImageRequestTest {
    private val card = CharacterCard("card", "Synthetic", editMode = CharacterEditMode.STRUCTURED,
        characters = listOf(CharacterInfo("bound", "Player", imagePrompt = "green_eyes"),
            CharacterInfo("other", "Companion", imagePrompt = "brown_hair")), createdAt = 1, updatedAt = 1)
    private val direct = PlayerImageProfile(positivePrompt = "silver_hair, blue_eyes", negativePrompt = "red_eyes")
    private val visible = """{"baseCaption":"outdoors","playerInScene":true,"characters":[{"caption":"brown_hair, standing","sourceId":"character:other"},{"caption":"walking","sourceId":"player"}]}"""
    private val absent = """{"baseCaption":"outdoors","playerInScene":false,"characters":[{"caption":"brown_hair, standing","sourceId":"character:other"}]}"""

    @Test fun normalAndDebugDesignSendFixedReferenceToActualAiAndOnlyInjectPlayerSlot() = runBlocking {
        for (debug in listOf(false, true)) withResponses(listOf(visible)) { server ->
            val plan = design(server, direct, debug)
            assertEquals(2, server.requests.size)
            assertFalse(server.requests.first().toString().contains("silver_hair, blue_eyes"))
            assertTrue(server.requests.last().toString().contains("silver_hair, blue_eyes"))
            assertTrue(server.requests.last().toString().contains("red_eyes"))
            assertTrue(server.requests.first().toString().contains("playerInScene"))
            for (model in NovelAiImageModel.entries) {
                val wire = wire(plan, model).also { server.imageWires += it }
                assertEquals(listOf("brown_hair, standing", "silver_hair, blue_eyes, walking"), captions(wire, "v4_prompt"))
                assertEquals(listOf("", "red_eyes"), captions(wire, "v4_negative_prompt"))
                assertFalse(wire.getValue("input").jsonPrimitive.content.contains("silver_hair"))
                assertFalse(wire.toString().contains("sourceId"))
            }
        }
    }

    @Test fun bindingAloneAndHandwritingWithStaleBindingBothRemainUsable() = runBlocking {
        for ((profile, word) in listOf(
            PlayerImageProfile(character = PlayerCharacterReference(card.id, "bound")) to "green_eyes",
            direct.copy(character = PlayerCharacterReference("gone", "bound")) to "silver_hair, blue_eyes")) {
            withResponses(listOf(visible)) { server ->
                val body = wire(design(server, profile))
                assertEquals("$word, walking", captions(body, "v4_prompt")[1])
                assertTrue(server.requests.last().toString().contains(word))
            }
        }
        assertEquals("green_eyes", card.characters.first().imagePrompt)
    }

    @Test fun noProfileAndExplicitDisabledKeepOriginalDesignWithoutIdentityFields() = runBlocking {
        val original = """{"baseCaption":"outdoors","characters":[{"caption":"walking"}]}"""
        for (profile in listOf(null, direct.copy(enabled = false))) for (debug in listOf(false, true)) {
            withResponses(listOf(original)) { server ->
                val body = wire(design(server, profile, debug))
                assertEquals(listOf("walking"), captions(body, "v4_prompt"))
                assertFalse(server.requests.single().toString().contains("silver_hair"))
                assertFalse(server.requests.first().toString().contains("playerInScene"))
            }
        }
    }

    @Test fun absentPlayerNeitherGainsPlayerNorFixedWordsEvenWhenBindingIsUnavailable() = runBlocking {
        for (profile in listOf(direct, PlayerImageProfile(character = PlayerCharacterReference("gone", "bound")))) {
            withResponses(listOf(absent)) { server ->
                val body = wire(design(server, profile))
                assertEquals(listOf("brown_hair, standing"), captions(body, "v4_prompt"))
                assertFalse(body.toString().contains("silver_hair"))
                assertFalse(body.toString().contains("red_eyes"))
            }
        }
    }

    @Test fun syntaxRepairRetainsMomentIdentityContextForNormalAndDebugPaths() = runBlocking {
        for (debug in listOf(false, true)) withResponses(listOf("not json", visible)) { server ->
            val body = wire(design(server, direct, debug))
            assertEquals(3, server.requests.size)
            assertFalse(server.requests[1].toString().contains("silver_hair, blue_eyes"))
            assertTrue(server.requests[2].toString().contains("silver_hair, blue_eyes"))
            assertTrue(server.requests[1].toString().contains("playerInScene"))
            assertEquals("silver_hair, blue_eyes, walking", captions(body, "v4_prompt")[1])
        }
    }

    @Test fun invalidIdentityCannotReachImageSerializationOrInventMissingAppearance() = runBlocking {
        for (raw in listOf(visible.replace("\"playerInScene\":true,", ""),
            visible.replace("\"sourceId\":\"player\"", "\"sourceId\":\"character:unknown\""),
            visible.replace("\"playerInScene\":true", "\"playerInScene\":false"))) {
            withResponses(listOf(raw)) { server ->
                assertNotNull(runCatching { wire(design(server, direct)).also { server.imageWires += it } }.exceptionOrNull())
                assertEquals(0, server.imageWires.size)
            }
        }
        withResponses(listOf(visible)) { server ->
            assertNotNull(runCatching { design(server, PlayerImageProfile(character = PlayerCharacterReference("gone", "bound"))) }.exceptionOrNull())
        }
    }

    @Test fun savedPlanAndOldImageMetadataRemainIndependentOfNewConfiguration() = runBlocking {
        withResponses(listOf(visible)) { server ->
            val plan = design(server, direct)
            val checkpoint = MomentGenerationCheckpoint(imagePrompt = plan)
            val encoded = Json.encodeToString(MomentGenerationCheckpoint.serializer(), checkpoint)
            val decoded = Json.decodeFromString(MomentGenerationCheckpoint.serializer(), encoded).imagePrompt!!
            val metadata = decoded.toGeneratedImageMetadata("old.png", NovelAiImageSizePreset.SQUARE.imageSize)
            val post = MomentPost(id = "post", characterCardId = card.id, sessionId = "s", senderName = "Synthetic",
                text = "unchanged", imagePath = "old.png", imagePrompt = plan.baseCaption,
                generatedImageMetadata = metadata, scheduledAt = 1, generatedAt = 2, userLiked = true,
                imageVersions = listOf(MomentImageVersion("old", "old.png", plan.baseCaption, metadata)))
            val cold = Json.decodeFromString(MomentPost.serializer(), Json.encodeToString(MomentPost.serializer(), post))
            val replay = cold.generatedImageMetadata!!.toRegenerationDraft().toPromptPlan()
            assertEquals(plan.characterCaptions, replay.characterCaptions)
            assertEquals(wire(plan), wire(decoded))
            assertEquals(post, cold)
            assertEquals(2, server.requests.size)
            assertFalse(wire(replay).toString().contains("NEW_CONFIG_WORDS"))
        }
    }

    private suspend fun design(server: Responses, profile: PlayerImageProfile?, debug: Boolean = false): NovelAiPromptPlan {
        val research = NovelAiTagResearchService(object : NovelAiTagSearchPlanner {
            override suspend fun decide(taskInput: String, characterPrompts: List<Pair<String, String>>,
                imageBase64s: List<String>, model: ModelConfig, playerName: String?, botName: String,
                onRawText: (String) -> Unit) = NovelAiTagSearchDecisionResult(
                    decision = NovelAiTagSearchDecision(action = "finish", sceneDescription = "Synthetic moment scene"))
        }, object : NovelAiTagSearchClient {
            override suspend fun search(query: String): NovelAiTagSearchOutcome = error("External search prohibited")
        })
        val designer = NovelAiPromptDesigner(StreamingChatService(allowCleartextHttp = { true }), research,
            NovelAiPromptPostProcessor(emptyList()))
        val model = ModelConfig(id = "mock", displayName = "Synthetic", baseUrl = server.baseUrl,
            apiKey = "synthetic-key", modelName = "mock", createdAt = 1)
        val identity = PlayerImageIdentityPolicy.resolve(profile, card, "Synthetic Player")
        return withTimeout(10_000) {
            if (debug) designer.designForMomentDebug(card, "Synthetic moment scene", model,
                playerIdentity = identity).plan
            else designer.designForMoment(card, "Synthetic moment scene", model, playerIdentity = identity)
        }
    }

    private fun wire(plan: NovelAiPromptPlan, model: NovelAiImageModel = NovelAiImageModel.V4_5_FULL): JsonObject =
        Json.parseToJsonElement(NovelAiImageService().buildRequestBody(plan, NovelAiImageSizePreset.SQUARE.imageSize,
            NovelAiGenerationSettings.legacy(seed = 1, model = model))).jsonObject
    private fun captions(body: JsonObject, key: String) = body.getValue("parameters").jsonObject.getValue(key)
        .jsonObject.getValue("caption").jsonObject.getValue("char_captions").jsonArray
        .map { it.jsonObject.getValue("char_caption").jsonPrimitive.content }

    private suspend fun withResponses(replies: List<String>, block: suspend (Responses) -> Unit) {
        Responses(replies).use { server ->
            try { block(server) } finally {
                System.getProperty("momentPlayerEvidenceDir")?.let { directory ->
                    File(directory).apply { mkdirs() }.resolve("trace-${UUID.randomUUID()}.json").writeText(buildJsonObject {
                        put("mockRequests", JsonArray(server.requests.toList()))
                        put("mockResponses", JsonArray(replies.map(::JsonPrimitive)))
                        put("imageWires", JsonArray(server.imageWires.toList()))
                        put("externalHttpCalls", 0)
                    }.toString())
                }
            }
        }
    }
    private class Responses(private val replies: List<String>) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
        val imageWires = mutableListOf<JsonObject>()
        var rootResponses = 0
        val baseUrl get() = "http://127.0.0.1:${server.address.port}/v1"
        init {
            server.createContext("/v1/chat/completions") { exchange ->
                requests += Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
                val raw = if (requests.last().toString().contains("moment_player_caption"))
                    """{"playerCaption":"walking"}"""
                else replies.getOrElse(rootResponses++) { "unexpected extra request" }
                val event = buildJsonObject { putJsonArray("choices") { addJsonObject {
                    putJsonObject("delta") { put("content", raw) }; put("finish_reason", "stop")
                } } }
                val bytes = "data: $event\n\ndata: [DONE]\n\n".toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }
        override fun close() = server.stop(0)
    }
}
