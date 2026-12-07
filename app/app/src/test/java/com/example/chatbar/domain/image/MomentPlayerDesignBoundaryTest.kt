package com.example.chatbar.domain.image

import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.chat.StreamingChatService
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

/** Real text transport and image request serialization; all endpoints are local synthetic mocks. */
class MomentPlayerDesignBoundaryTest {
    private val card = CharacterCard("card", "Synthetic", editMode = CharacterEditMode.STRUCTURED,
        characters = listOf(CharacterInfo("npc", "Companion", imagePrompt = "brown_hair")),
        createdAt = 1, updatedAt = 1)
    private val profile = PlayerImageProfile(positivePrompt = "silver_hair", negativePrompt = "red_eyes")
    private val visible = """{"baseCaption":"outdoors","playerInScene":true,"characters":[{"caption":"standing","sourceId":"character:npc","center":{"x":0.2,"y":0.5}},{"caption":"walking","sourceId":"player","center":{"x":0.8,"y":0.5}}]}"""
    private val absent = """{"baseCaption":"outdoors","playerInScene":false,"characters":[{"caption":"standing","sourceId":"character:npc"}]}"""
    private val caption = """{"playerCaption":"walking"}"""

    @Test fun absentPlayerCannotLeakFixedAppearanceThroughSceneModelCopying() = runBlocking {
        for (debug in listOf(false, true)) mock({ _, request ->
            // A model which copies appearance when exposed to it, including when player is absent.
            if (request.toString().contains("silver_hair")) absent.replace("outdoors", "silver_hair").replace("standing", "silver_hair") else absent
        }) { server ->
            val plan = design(server, debug)
            assertEquals("outdoors", plan.designed!!.effectiveBaseCaption)
            assertEquals("standing", plan.designed!!.characters.single().caption)
            assertFalse(wire(plan).toString().contains("silver_hair"))
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun playerReferenceGoesOnlyToPlayerWriterWhoseOtherOutputsAreIgnored() = runBlocking {
        for (debug in listOf(false, true)) mock({ _, request -> if (isCaption(request))
            """{"playerCaption":"walking","baseCaption":"silver_hair","playerInScene":false,"characters":[{"caption":"silver_hair","sourceId":"character:npc"}]}"""
            else visible }) { server ->
            val plan = design(server, debug)
            assertEquals(2, server.requests.size)
            assertFalse(server.requests.first().toString().contains("silver_hair"))
            assertTrue(server.requests.last().toString().contains("silver_hair"))
            assertTrue(server.requests.last().toString().contains("red_eyes"))
            assertEquals("outdoors", plan.designed!!.effectiveBaseCaption)
            assertEquals("standing", plan.designed!!.characters.first().caption)
            assertEquals(DesignedCharacterCenter(0.2f, 0.5f), plan.designed!!.characters.first().center)
            val body = wire(plan)
            assertEquals(listOf("standing", "silver_hair, walking"), captions(body, "v4_prompt"))
            assertEquals(listOf("", "red_eyes"), captions(body, "v4_negative_prompt"))
        }
    }

    @Test fun legitimateMatchingNpcAppearanceIsNotStripped() = runBlocking {
        mock({ _, request -> if (isCaption(request)) caption else visible.replace("standing", "silver_hair, standing") }) { server ->
            assertEquals("silver_hair, standing", captions(wire(design(server)), "v4_prompt").first())
        }
    }

    @Test fun validJsonMissingPresenceOrSourceGetsOneRepairInNormalAndDebug() = runBlocking {
        for (debug in listOf(false, true)) for (raw in listOf(
            visible.replace("\"playerInScene\":true,", ""),
            visible.replace(",\"sourceId\":\"player\"", ""))) {
            mock({ n, request -> if (isCaption(request)) caption else if (n == 0) raw else visible }) { server ->
                val body = wire(design(server, debug))
                assertEquals("silver_hair, walking", captions(body, "v4_prompt")[1])
                assertEquals(3, server.requests.size)
                assertFalse(server.requests[1].toString().contains("silver_hair"))
                assertTrue(server.requests[1].toString().contains("synthetic brief"))
            }
        }
    }

    @Test fun syntaxAndIdentityShareOneRepairRatherThanRestartingBudget() = runBlocking {
        for (debug in listOf(false, true)) mock({ n, _ -> if (n == 0) "not json" else visible.replace("\"playerInScene\":true,", "") }) { server ->
            assertNotNull(runCatching { design(server, debug) }.exceptionOrNull())
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun identityRepairCannotRedesignKnownSceneSlotsOrPositions() = runBlocking {
        val missing = visible.replace("\"playerInScene\":true,", "")
        for (changed in listOf(visible.replace("outdoors", "indoors"),
            visible.replace("standing", "running"), visible.replace("0.2", "0.4"),
            visible.replace("character:npc", "new"), visible.replace("\"playerInScene\":true", "\"playerInScene\":false"))) {
            mock({ n, _ -> if (n == 0) missing else changed }) { server ->
                assertNotNull(runCatching { design(server) }.exceptionOrNull())
                assertEquals(2, server.requests.size)
            }
        }
    }

    @Test fun missingIdentityMustNotEraseExplicitPlayerPresenceDuringRepair() = runBlocking {
        val missing = visible.replace(",\"sourceId\":\"player\"", "")
        val erased = visible.replace("\"playerInScene\":true", "\"playerInScene\":false")
            .replace("\"sourceId\":\"player\"", "\"sourceId\":\"new\"")
        for (debug in listOf(false, true)) mock({ n, _ -> if (n == 0) missing else erased }) { server ->
            assertNotNull(runCatching { design(server, debug) }.exceptionOrNull())
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun captionRepairUsesRemainingBudgetButCannotSpendItTwice() = runBlocking {
        for (rootNeedsRepair in listOf(false, true)) mock({ n, request ->
            if (isCaption(request)) if (n == 1 || rootNeedsRepair) "bad caption json" else caption
            else if (rootNeedsRepair && n == 0) "bad root json" else visible
        }) { server ->
            val result = runCatching { design(server) }
            assertEquals(3, server.requests.size)
            if (rootNeedsRepair) assertTrue(result.isFailure)
            else assertEquals("silver_hair, walking", captions(wire(result.getOrThrow()), "v4_prompt")[1])
        }
    }

    @Test fun invalidUserBindingDoesNotTriggerModelRepairOrPlayerWriter() = runBlocking {
        mock({ _, _ -> visible }) { server ->
            assertNotNull(runCatching { design(server, appearance = PlayerImageProfile(
                character = PlayerCharacterReference("missing", "person"))) }.exceptionOrNull())
            assertEquals(1, server.requests.size)
        }
    }

    private fun isCaption(request: JsonObject) = request.toString().contains("moment_player_caption")
    private suspend fun design(server: Mock, debug: Boolean = false, appearance: PlayerImageProfile = profile): NovelAiPromptPlan {
        val research = NovelAiTagResearchService(object : NovelAiTagSearchPlanner {
            override suspend fun decide(taskInput: String, characterPrompts: List<Pair<String, String>>,
                imageBase64s: List<String>, model: ModelConfig, playerName: String?, botName: String,
                onRawText: (String) -> Unit) = NovelAiTagSearchDecisionResult(decision =
                NovelAiTagSearchDecision(action = "finish", sceneDescription = "synthetic scene"))
        }, object : NovelAiTagSearchClient {
            override suspend fun search(query: String): NovelAiTagSearchOutcome = error("No external calls")
        })
        val designer = NovelAiPromptDesigner(StreamingChatService(allowCleartextHttp = { true }), research,
            NovelAiPromptPostProcessor(emptyList()))
        val model = ModelConfig(id = "mock", displayName = "Synthetic", baseUrl = server.url, apiKey = "synthetic-key", modelName = "mock", createdAt = 1)
        val identity = PlayerImageIdentityPolicy.resolve(appearance, card, "Player")
        return withTimeout(10_000) {
            if (debug) designer.designForMomentDebug(card, "synthetic brief", model, playerIdentity = identity).plan
            else designer.designForMoment(card, "synthetic brief", model, playerIdentity = identity)
        }
    }
    private fun wire(plan: NovelAiPromptPlan) = Json.parseToJsonElement(NovelAiImageService().buildRequestBody(plan,
        NovelAiImageSizePreset.SQUARE.imageSize, NovelAiGenerationSettings.legacy(seed = 1, model = NovelAiImageModel.V4_5_FULL))).jsonObject
    private fun captions(body: JsonObject, key: String) = body["parameters"]!!.jsonObject[key]!!.jsonObject["caption"]!!
        .jsonObject["char_captions"]!!.jsonArray.map { it.jsonObject["char_caption"]!!.jsonPrimitive.content }
    private suspend fun mock(reply: (Int, JsonObject) -> String, block: suspend (Mock) -> Unit) {
        Mock(reply).use { server -> try { block(server) } finally {
            System.getProperty("momentPlayerEvidenceDir")?.let { directory -> File(directory).apply { mkdirs() }
                .resolve("r1-${UUID.randomUUID()}.json").writeText(buildJsonObject {
                    put("requests", JsonArray(server.requests.toList())); put("responses", JsonArray(server.responses.toList()))
                }.toString()) }
        } }
    }
    private class Mock(reply: (Int, JsonObject) -> String) : AutoCloseable {
        val requests: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
        val responses: MutableList<JsonPrimitive> = Collections.synchronizedList(mutableListOf())
        private val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url get() = "http://127.0.0.1:${http.address.port}/v1"
        init { http.createContext("/v1/chat/completions") { exchange ->
            val request = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
            val raw = reply(requests.size, request); requests += request; responses += JsonPrimitive(raw)
            val event = buildJsonObject { putJsonArray("choices") { addJsonObject {
                putJsonObject("delta") { put("content", raw) }; put("finish_reason", "stop")
            } } }
            val bytes = "data: $event\n\ndata: [DONE]\n\n".toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }
        }; http.start() }
        override fun close() = http.stop(0)
    }
}
