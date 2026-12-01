package com.example.chatbar.domain.rag

import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.ChunkSourceType
import com.example.chatbar.data.local.entity.VectorChunk

/**
 * RAG 向量块持久化仓库
 *
 * 使用 JsonFileStorage 存储向量块，以 chunk ID 为文件名。
 * 目录结构: entities/vector_chunks/{chunkId}.json
 */
class RagRepository(private val storage: JsonFileStorage) {

    companion object {
        private const val ENTITY_TYPE = "vector_chunks"
    }

    /**
     * 批量保存向量块
     */
    suspend fun saveChunks(chunks: List<VectorChunk>) {
        val entityMap = chunks.associate { it.id to it }
        storage.saveAllUncached(ENTITY_TYPE, entityMap, VectorChunk.serializer())
    }

    suspend fun getChunkById(chunkId: String): VectorChunk? =
        storage.loadEntity(ENTITY_TYPE, chunkId, VectorChunk.serializer())

    suspend fun deleteChunkById(chunkId: String) {
        storage.deleteEntityUncached(ENTITY_TYPE, chunkId)
    }

    /**
     * 按来源类型和来源ID查询向量块
     */
    suspend fun getChunksBySource(
        sourceType: ChunkSourceType,
        sourceId: String
    ): List<VectorChunk> {
        return storage.queryUncached(ENTITY_TYPE, VectorChunk.serializer()) { chunk ->
            chunk.sourceType == sourceType && chunk.sourceId == sourceId
        }
    }

    /**
     * 删除指定来源的所有向量块
     */
    suspend fun deleteChunksBySource(
        sourceType: ChunkSourceType,
        sourceId: String,
        requireSuccessfulDelete: Boolean = false
    ) {
        storage.deleteWhereUncached(ENTITY_TYPE, VectorChunk.serializer(), requireSuccessfulDelete) { chunk ->
            chunk.sourceType == sourceType && chunk.sourceId == sourceId
        }
    }

    /**
     * 按原文档ID删除对应的 RAG 向量块
     */
    suspend fun deleteChunksByDocumentId(docId: String) {
        storage.deleteWhereUncached(ENTITY_TYPE, VectorChunk.serializer()) { chunk ->
            chunk.sourceType == ChunkSourceType.DOCUMENT && chunk.metadata["originalDocId"] == docId
        }
    }

    suspend fun deleteChatMemoryDependingOnActionReply(sessionId: String, messageId: String) {
        storage.deleteWhereUncached(ENTITY_TYPE, VectorChunk.serializer()) { chunk ->
            chunk.isChatMemoryForSession(sessionId) && ChatMemoryIndexPolicy.isAutomaticChunk(chunk) &&
                messageId in chunk.actionChoiceSourceIds()
        }
    }
    suspend fun deleteAllChunksBySourceType(sourceType: ChunkSourceType) {
        storage.deleteWhereUncached(ENTITY_TYPE, VectorChunk.serializer()) { it.sourceType == sourceType }
    }

    suspend fun getChunksByMessageId(messageId: String): List<VectorChunk> {
        return storage.queryUncached(ENTITY_TYPE, VectorChunk.serializer()) { chunk ->
            chunk.messageId == messageId || chunk.metadataMessageIds().contains(messageId)
        }
    }

    /**
     * 获取某会话的所有向量块（CHAT_MEMORY 类型 + sourceId == sessionId）
     */
    suspend fun getAllChunksForSession(sessionId: String): List<VectorChunk> {
        return storage.queryUncached(ENTITY_TYPE, VectorChunk.serializer()) { chunk ->
            chunk.sourceType == ChunkSourceType.CHAT_MEMORY && chunk.sourceId == sessionId
        }
    }

    /** 逐块读取会话 RAG，供大型存档流式写出。 */
    suspend fun forEachChunkForSession(
        sessionId: String,
        action: suspend (VectorChunk) -> Unit
    ) {
        storage.forEachUncached(
            entityType = ENTITY_TYPE,
            serializer = VectorChunk.serializer(),
            predicate = { chunk ->
                chunk.sourceType == ChunkSourceType.CHAT_MEMORY && chunk.sourceId == sessionId
            },
            action = action
        )
    }

    /** 原子切换当前会话 RAG；新块逐条写入暂存目录。 */
    suspend fun replaceChunksForSessionStreaming(
        sessionId: String,
        producer: suspend (emit: suspend (VectorChunk) -> Unit) -> Unit
    ) {
        storage.replaceWhereStreamingUncached(
            entityType = ENTITY_TYPE,
            serializer = VectorChunk.serializer(),
            predicate = { chunk ->
                chunk.sourceType == ChunkSourceType.CHAT_MEMORY && chunk.sourceId == sessionId
            }
        ) { emit ->
            producer { chunk ->
                val normalized = chunk.copy(
                    sourceType = ChunkSourceType.CHAT_MEMORY,
                    sourceId = sessionId
                )
                emit(normalized.id, normalized)
            }
        }
    }

    /** 新T块保存成功后清理同来源旧自动块；手动块和长期记忆旧块不受影响。 */
    internal suspend fun deleteSupersededAutomaticChatMemory(
        sessionId: String,
        sourceTurnId: String?,
        messageIds: Set<String>,
        keepChunkIds: Set<String>,
        keepCurrent: ChatMemoryProjection? = null
    ): Int {
        val chunks = getAllChunksForSession(sessionId)
        val currentIds = chunks.filter { chunk ->
            keepCurrent?.matches(chunk) == true
        }.map { it.id }
        val idsToDelete = automaticChatMemoryChunkIdsToReplace(
            chunks = chunks,
            sourceTurnId = sourceTurnId,
            messageIds = messageIds,
            keepChunkIds = keepChunkIds + currentIds
        )
        idsToDelete.forEach { id -> storage.deleteEntityUncached(ENTITY_TYPE, id) }
        return idsToDelete.size
    }

    internal suspend fun scanReplyMemory(
        sessionId: String,
        sourceTurnId: String?,
        messageId: String,
        visit: suspend (VectorChunk) -> Unit
    ) {
        storage.scanEntityRecords(ENTITY_TYPE, VectorChunk.serializer()) { chunk ->
            if (chunk.isAutomaticReplyMemory(sessionId, sourceTurnId, messageId)) visit(chunk)
        }
    }

    internal suspend fun deleteReplyMemoryIfUnchanged(chunk: VectorChunk) {
        storage.deleteUncachedIfUnchanged(ENTITY_TYPE, chunk.id, chunk, VectorChunk.serializer())
    }

    /** 完整重建成功后只保留本次生成的自动块；所有手动块永久保留。 */
    suspend fun deleteObsoleteAutomaticChatMemory(
        sessionId: String,
        keepChunkIds: Set<String>
    ): Int {
        val idsToDelete = getAllChunksForSession(sessionId)
            .filter(ChatMemoryIndexPolicy::isAutomaticChunk)
            .map { it.id }
            .filterNot { it in keepChunkIds }
            .toSet()
        idsToDelete.forEach { id -> storage.deleteEntityUncached(ENTITY_TYPE, id) }
        return idsToDelete.size
    }

    /** 清理已删除消息的孤儿记忆，以及旧版本产生的同消息重复记忆。 */
    suspend fun pruneChatMemory(
        sessionId: String,
        liveMessageIds: Set<String>
    ): Int {
        val idsToDelete = chatMemoryChunkIdsToPrune(
            chunks = getAllChunksForSession(sessionId),
            liveMessageIds = liveMessageIds
        )
        idsToDelete.forEach { id ->
            storage.deleteEntityUncached(ENTITY_TYPE, id)
        }
        return idsToDelete.size
    }

    /** 获取某角色卡的参考文档向量块。 */
    suspend fun getAllChunksForCharacter(characterId: String): List<VectorChunk> {
        return storage.queryUncached(ENTITY_TYPE, VectorChunk.serializer()) { chunk ->
            chunk.sourceId == characterId && chunk.sourceType == ChunkSourceType.DOCUMENT
        }
    }

    /** 一次扫描加载本轮实际需要的文档和长期记忆来源。 */
    suspend fun getChunksForRetrieval(
        characterId: String?,
        sessionId: String?
    ): List<VectorChunk> {
        if (characterId == null && sessionId == null) return emptyList()
        return storage.queryUncached(ENTITY_TYPE, VectorChunk.serializer()) { chunk ->
            (characterId != null &&
                chunk.sourceType == ChunkSourceType.DOCUMENT &&
                chunk.sourceId == characterId) ||
                (sessionId != null &&
                    chunk.sourceType == ChunkSourceType.CHAT_MEMORY &&
                    chunk.sourceId == sessionId)
        }
    }

    /**
     * 获取所有向量块
     */
    suspend fun getAllChunks(): List<VectorChunk> {
        return storage.queryUncached(ENTITY_TYPE, VectorChunk.serializer()) { true }
    }
}

internal fun chatMemoryChunkIdsToPrune(
    chunks: List<VectorChunk>,
    liveMessageIds: Set<String>
): Set<String> {
    val idsToDelete = mutableSetOf<String>()
    val liveChunks = chunks.filter { chunk ->
        val messageIds = chunk.metadataMessageIds() + listOfNotNull(chunk.messageId) + chunk.actionChoiceSourceIds()
        val isOrphan = !ChatMemoryIndexPolicy.isManualChunk(chunk) && messageIds.any { it !in liveMessageIds }
        if (isOrphan) idsToDelete.add(chunk.id)
        !isOrphan
    }

    liveChunks
        .filter { it.metadata["indexMode"] == "single_message_contextual" && !ChatMemoryIndexPolicy.isManualChunk(it) }
        .groupBy { chunk ->
            (chunk.metadataMessageIds() + listOfNotNull(chunk.messageId))
                .sorted()
                .joinToString(",")
        }
        .filterKeys { it.isNotBlank() }
        .values
        .forEach { duplicates ->
            val keep = duplicates.maxWithOrNull(compareBy<VectorChunk> { it.createdAt }.thenBy { it.id })
            duplicates.filterNot { it.id == keep?.id }.forEach { idsToDelete.add(it.id) }
        }

    return idsToDelete
}

internal fun automaticChatMemoryChunkIdsToReplace(
    chunks: List<VectorChunk>,
    sourceTurnId: String?,
    messageIds: Set<String>,
    keepChunkIds: Set<String>
): Set<String> = chunks.asSequence()
    .filter(ChatMemoryIndexPolicy::isAutomaticChunk)
    .filter { chunk ->
        val sameTurn = sourceTurnId != null && chunk.metadata["sourceTurnId"] == sourceTurnId
        val overlapsMessages = chunk.metadataMessageIds().any { it in messageIds } ||
            chunk.messageId?.let { it in messageIds } == true
        sameTurn || overlapsMessages
    }
    .map { it.id }
    .filterNot { it in keepChunkIds }
    .toSet()

internal fun VectorChunk.isChatMemoryForSession(sessionId: String): Boolean =
    sourceType == ChunkSourceType.CHAT_MEMORY && sourceId == sessionId

internal fun VectorChunk.actionChoiceSourceIds(): Set<String> {
    if (metadata["indexMode"] != ChatMemoryIndexPolicy.INDEX_MODE) return emptySet()
    return metadata[ChatMemoryIndexPolicy.ACTION_CHOICE_SOURCE_IDS]?.split(",").orEmpty()
        .filterTo(mutableSetOf(), String::isNotBlank)
}

internal fun VectorChunk.isAutomaticReplyMemory(sessionId: String, sourceTurnId: String?, messageId: String): Boolean =
    isChatMemoryForSession(sessionId) && ChatMemoryIndexPolicy.isAutomaticChunk(this) &&
        (sourceTurnId != null && metadata["sourceTurnId"] == sourceTurnId ||
            messageId == this.messageId || messageId in metadataMessageIds() || messageId in actionChoiceSourceIds())

private const val CURRENT_REPLY_REMOVALS = "currentForReplyRemovals"
private const val CURRENT_REPLY_SOURCE_PROOF = "currentReplySourceProof"

internal fun VectorChunk.isCurrentForReplyRemoval(id: String): Boolean =
    metadata[CURRENT_REPLY_REMOVALS]?.split(',')?.contains(id) == true

internal val VectorChunk.currentReplySourceProof: String?
    get() = metadata[CURRENT_REPLY_SOURCE_PROOF]

internal fun VectorChunk.withCurrentReplyRemovals(ids: List<String>, sourceProof: String?): VectorChunk =
    copy(metadata = if (ids.isEmpty() || sourceProof == null) metadata - CURRENT_REPLY_REMOVALS - CURRENT_REPLY_SOURCE_PROOF
        else metadata + (CURRENT_REPLY_REMOVALS to ids.joinToString(",")) + (CURRENT_REPLY_SOURCE_PROOF to sourceProof))

internal fun VectorChunk.metadataMessageIds(): Set<String> {
    return metadata["messageIds"]
        ?.split(",")
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
        .orEmpty()
}
