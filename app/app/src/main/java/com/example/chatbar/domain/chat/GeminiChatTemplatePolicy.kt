package com.example.chatbar.domain.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object GeminiChatTemplatePolicy {
    fun adaptMessages(messages: List<ChatApiMessage>): List<ChatApiMessage> {
        if (messages.isEmpty()) return messages

        val leadingSystems = messages.takeWhile { it.role == "system" }
        val conversation = messages.drop(leadingSystems.size)
        val firstUser = conversation.indexOfFirst { it.role == "user" }
        val lastUser = conversation.indexOfLast { it.role == "user" }
        val result = mutableListOf<ChatApiMessage>()

        if (firstUser < 0) {
            if (conversation.isEmpty()) {
                return listOf(ChatApiMessage("user", quote(messages)))
            }
            addSystem(result, leadingSystems)
            result.add(ChatApiMessage("user", quote(conversation)))
            return result
        }

        addSystem(result, leadingSystems)
        var first = conversation[firstUser]
        if (firstUser > 0) {
            first = first.copy(content = combine(quote(conversation.take(firstUser)), first.content))
        }
        result.add(first)
        val pendingSystems = mutableListOf<ChatApiMessage>()
        fun flushPendingSystemsToUser() {
            if (pendingSystems.isEmpty()) return
            val combinedPrefix = pendingSystems.map { it.content }.reduce(::combine)
            pendingSystems.clear()
            val previous = result.last()
            if (previous.role == "user") {
                result[result.lastIndex] = previous.copy(content = combine(previous.content, combinedPrefix))
            } else {
                result.add(ChatApiMessage("user", combinedPrefix))
            }
        }
        for (index in firstUser + 1..lastUser) {
            val message = conversation[index]
            if (message.role == "system") {
                // Never append mid-conversation system/HEAD blocks into a preceding assistant turn:
                // doing so causes Gemini to mimic `[{"role":"system","content":"【HEAD｜..."}]` in its own replies.
                pendingSystems.add(message)
                continue
            }
            val effectiveMessage = if (message.role == "user" && pendingSystems.isNotEmpty()) {
                val combinedPrefix = pendingSystems.map { it.content }.reduce(::combine)
                pendingSystems.clear()
                message.copy(content = combine(combinedPrefix, message.content))
            } else {
                if (message.role == "assistant" && pendingSystems.isNotEmpty()) {
                    // Preserve chronological order when system blocks sit between two assistant turns
                    // (e.g. CCB contract confirmation -> START/character settings -> context approval).
                    flushPendingSystemsToUser()
                }
                message
            }
            val previous = result.last()
            if (effectiveMessage.role == previous.role) {
                result[result.lastIndex] = previous.copy(content = combine(previous.content, effectiveMessage.content))
            } else {
                result.add(effectiveMessage)
            }
        }
        if (lastUser < conversation.lastIndex) {
            val previous = result.last()
            val trailing = conversation.drop(lastUser + 1)
            val tail = if (trailing.all { it.role == "system" }) {
                trailing.map { it.content }.reduce(::combine)
            } else {
                quote(trailing)
            }
            result[result.lastIndex] = previous.copy(content = combine(previous.content, tail))
        }
        return result
    }

    private fun addSystem(result: MutableList<ChatApiMessage>, messages: List<ChatApiMessage>) {
        if (messages.isEmpty()) return
        result.add(ChatApiMessage("system", messages.map { it.content }.reduce(::combine)))
    }

    // Preserve the original role and wording when the provider cannot represent that turn natively.
    private fun quote(messages: List<ChatApiMessage>): JsonPrimitive = JsonPrimitive(
        JsonArray(messages.map { message ->
            buildJsonObject {
                put("role", message.role)
                put("content", message.content)
            }
        }).toString()
    )

    private fun combine(first: JsonElement, second: JsonElement): JsonElement {
        if (first is JsonPrimitive && first.isString && second is JsonPrimitive && second.isString) {
            return JsonPrimitive(first.content + "\n\n" + second.content)
        }
        return JsonArray(parts(first) + parts(second))
    }

    private fun parts(content: JsonElement): List<JsonElement> = when (content) {
        is JsonArray -> content
        else -> listOf(buildJsonObject {
            put("type", "text")
            put("text", content)
        })
    }
}
