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
    val snippet: String, val role: MessageRole?, val createdAt: Long
)
data class ChatSearchPage(val hits: List<ChatSearchHit>, val total: Int, val limit: Int)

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
            val order = compareBy<ChatSearchHit> { it.messageId != null }
                .thenByDescending { it.createdAt }.thenBy { it.sessionId }.thenBy { it.messageId }
            val hits = TreeSet(order)
            var total = 0
            fun add(hit: ChatSearchHit) { total++; hits.add(hit); if (hits.size > limit) hits.pollLast() }
            val metadata = if (sessionId == null) SessionMetadataSearch(storage, needle) else null
            suspend fun acceptSession(session: ChatSession) {
                currentCoroutineContext().ensureActive()
                if (sessionId == null || session.id == sessionId) {
                    val title = session.displayTitleOverride?.takeIf { it.isNotBlank() } ?: session.title
                    sessions[session.id] = Session(session.id, title)
                    metadata?.match(session)?.let { label ->
                        add(ChatSearchHit(session.id, null, title, label, null, session.updatedAt))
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
            if (sessions.isEmpty()) return@withContext ChatSearchPage(hits.toList(), total, limit)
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
            ChatSearchPage(hits.toList(), total, limit)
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
    private var cardIds: Set<String>? = null
    private val matches = mutableMapOf<String, Boolean>()
    private var player: PlayerSetting? = null
    private var outlineVisible: Boolean? = null

    private fun String?.matchesText() = this?.contains(needle, ignoreCase = true) == true

    suspend fun match(session: ChatSession): String? {
        if (session.title.matchesText() || session.displayTitleOverride.matchesText()) return "会话名称"
        if (session.playerName.isNullOrBlank() || session.playerSetting.isNullOrBlank()) {
            if (player == null) player = try {
                storage.loadSingleton("player_setting", PlayerSetting.serializer()) ?: PlayerSetting()
            } catch (_: JsonFileStorage.SingletonReadException) {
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
        false
    }.also { outlineVisible = it }

    private suspend fun matchesCard(id: String): Boolean {
        matches[id]?.let { return it }
        val ids = cardIds ?: try {
            storage.listEntityIdsUncached("character_cards").toHashSet()
        } catch (_: java.io.IOException) {
            emptySet<String>()
        }.also { cardIds = it }
        if (id !in ids) return false
        val card = storage.loadEntity("character_cards", id, CharacterCard.serializer())
        val found = card != null && card.id == id && (
            card.name.matchesText() || card.effectiveBotName.matchesText() ||
                (card.editMode == CharacterEditMode.STRUCTURED && card.characters.any { it.name.matchesText() })
            )
        matches[id] = found
        return found
    }
}
