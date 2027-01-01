package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.AppSettings
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterEditMode
import com.example.chatbar.data.local.entity.PlayerSetting
import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.ChatSession
import com.example.chatbar.data.local.entity.MessageRole
import com.example.chatbar.data.local.JsonFileStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.TreeSet
import kotlinx.serialization.Serializable

@Serializable
private data class SearchMessageOwner(val sessionId: String)

data class ChatSearchHit(
    val sessionId: String, val messageId: String?, val title: String,
    val snippet: String, val role: MessageRole?, val createdAt: Long,
    val titleMatch: Boolean = false
)
data class ChatSearchPage(val hits: List<ChatSearchHit>, val total: Int, val limit: Int, val incompleteMetadata: Boolean = false)

/** Full persisted current bodies, independent of the visible/paged chat window. No writes or API calls. */
class ChatBodySearch(private val storage: JsonFileStorage) {
    private val memo = JsonFileStorage.SelectionMemo<SearchMessageOwner, ChatMessage>()

    suspend fun search(query: String, sessionId: String? = null, limit: Int = 200): ChatSearchPage =
        withContext(Dispatchers.IO) {
            require(limit in 1..500)
            val needle = query.trim()
            if (needle.isEmpty()) return@withContext ChatSearchPage(emptyList(), 0, limit)
            data class Session(val id: String, val title: String)
            val sessions = linkedMapOf<String, Session>()
            val order = compareByDescending<ChatSearchHit> { it.titleMatch }
                .thenByDescending { it.createdAt }.thenBy { it.sessionId }.thenBy { it.messageId }
            val sessionHits = TreeSet(order)
            val messageHits = TreeSet(order)
            var total = 0
            fun add(hit: ChatSearchHit) {
                total++
                val hits = if (hit.messageId == null) sessionHits else messageHits
                hits.add(hit)
                if (hits.size > limit) hits.pollLast()
            }
            val metadata = if (sessionId == null) SessionMetadataSearch(storage, needle) else null
            suspend fun acceptSession(session: ChatSession) {
                currentCoroutineContext().ensureActive()
                if (sessionId == null || session.id == sessionId) {
                    val title = session.displayTitleOverride?.takeIf { it.isNotBlank() } ?: session.title
                    sessions[session.id] = Session(session.id, title)
                    if (metadata != null) {
                        val titleMatch = session.title.contains(needle, true) || title.contains(needle, true)
                        val label = if (titleMatch) "会话名称" else metadata.match(session)
                        if (label != null) add(ChatSearchHit(session.id, null, title, label, null, session.updatedAt, titleMatch))
                    }
                }
            }
            if (sessionId == null) {
                storage.scanEntityRecords("chat_sessions", ChatSession.serializer(), action = ::acceptSession)
            } else {
                storage.loadEntity("chat_sessions", sessionId, ChatSession.serializer(), requireReadable = true)
                    ?.let { session ->
                        if (session.id != sessionId) throw java.io.IOException("会话记录归属不匹配")
                        acceptSession(session)
                    }
            }
            if (sessions.isEmpty()) return@withContext ChatSearchPage(emptyList(), 0, limit)
            suspend fun acceptMessage(message: ChatMessage) {
                currentCoroutineContext().ensureActive()
                val owner = sessions[message.sessionId]
                if (owner != null) {
                    val text = message.displayContent
                    val index = text.indexOf(needle, ignoreCase = true)
                    if (index >= 0) add(ChatSearchHit(owner.id, message.id, owner.title,
                        snippet(text, index, needle.length), message.role, message.createdAt))
                }
            }
            if (sessionId == null) {
                storage.scanEntityRecords("chat_messages", ChatMessage.serializer(), action = ::acceptMessage)
            } else {
                // The filename prefix is only a coarse filter: opaque IDs may overlap.
                val scan = JsonFileStorage.SelectionMemo.Scan(memo)
                for (id in storage.listEntityIdsUncached("chat_messages")) {
                    currentCoroutineContext().ensureActive()
                    if (!id.startsWith("${sessionId}_")) continue
                    val message = storage.loadEntityIfSelected("chat_messages", id,
                        ChatMessage.serializer(), SearchMessageOwner.serializer(), scan) { owner ->
                        if (owner.sessionId.isBlank()) throw java.io.IOException("消息记录缺少明确会话归属")
                        owner.sessionId == sessionId
                    }
                    if (message != null) acceptMessage(message)
                }
            }
            // Keep both categories visible. Either category can use the other's spare capacity.
            val sessionCount = minOf(sessionHits.size, limit - minOf(messageHits.size, limit / 2))
            val hits = sessionHits.take(sessionCount) + messageHits.take(limit - sessionCount)
            ChatSearchPage(hits, total, limit, metadata?.incomplete == true)
        }

    private fun snippet(text: String, index: Int, length: Int): String {
        var start = (index - 48).coerceAtLeast(0)
        var end = (index + length + 80).coerceAtMost(text.length)
        if (start > 0 && text[start].isLowSurrogate() && text[start - 1].isHighSurrogate()) start--
        if (end < text.length && end > 0 && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end++
        return (if (start > 0) "…" else "") + text.substring(start, end) + if (end < text.length) "…" else ""
    }
}

/** Per-query allowlist. Only the matching label is shown, never the underlying setting. */
private class SessionMetadataSearch(private val storage: JsonFileStorage, private val needle: String) {
    var incomplete = false
        private set
    private var cardIds: Set<String>? = null
    private val matches = mutableMapOf<String, Boolean>()
    private var player: PlayerSetting? = null
    private var outlineVisible: Boolean? = null

    private fun String?.matchesText() = this?.contains(needle, ignoreCase = true) == true

    suspend fun match(session: ChatSession): String? {
        if (session.playerName.isNullOrBlank() || session.playerSetting.isNullOrBlank()) {
            if (player == null) player = try {
                storage.loadSingleton("player_setting", PlayerSetting.serializer()) ?: PlayerSetting()
            } catch (_: JsonFileStorage.SingletonReadException) {
                incomplete = true
                PlayerSetting()
            }
        }
        val name = session.playerName?.takeIf { it.isNotBlank() } ?: player?.playerName
        val persona = session.playerSetting?.takeIf { it.isNotBlank() } ?: player?.globalPersona
        return when {
            name.matchesText() -> "玩家名称"
            persona.matchesText() -> "玩家设定"
            session.supplementarySetting.matchesText() -> "补充设定"
            session.replyLanguage.matchesText() -> "回复语言"
            session.voiceLanguage.matchesText() -> "语音语言"
            session.storyOutlineCoreTone.matchesText() && showOutline() -> "剧情大纲基调"
            matchesCard(session.characterCardId) -> "角色卡"
            else -> null
        }
    }

    private suspend fun showOutline(): Boolean = outlineVisible ?: try {
        storage.loadSingleton("app_settings", AppSettings.serializer())?.storyOutlineEnabled ?: true
    } catch (_: JsonFileStorage.SingletonReadException) {
        incomplete = true
        false
    }.also { outlineVisible = it }

    private suspend fun matchesCard(id: String): Boolean {
        matches[id]?.let { return it }
        val ids = cardIds ?: try {
            storage.listEntityIdsUncached("character_cards").toHashSet()
        } catch (_: java.io.IOException) {
            incomplete = true
            emptySet<String>()
        }.also { cardIds = it }
        if (id !in ids) return false
        val card = try {
            storage.loadEntity("character_cards", id, CharacterCard.serializer(), requireReadable = true)
        } catch (_: java.io.IOException) {
            incomplete = true
            null
        }
        if (card != null && card.id != id) incomplete = true
        val found = card != null && card.id == id && (
            card.name.matchesText() || card.effectiveBotName.matchesText() ||
                (card.editMode == CharacterEditMode.STRUCTURED && card.characters.any { it.name.matchesText() })
            )
        matches[id] = found
        return found
    }
}
