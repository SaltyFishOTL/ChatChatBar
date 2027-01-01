package com.example.chatbar.domain.draft

import kotlinx.serialization.Serializable

/** Device-local cleanup control. It is not authored content or an archive entity. */
@Serializable
internal data class DraftAssetRetirement(
    val id: String,
    val epoch: String,
    val files: List<DraftRetirementFile>,
    val directories: List<DraftRetirementDirectory>,
    val requireFileDeletion: Boolean,
    val originKey: String? = null,
    val discardedDraftId: String? = null,
    val discardedDraftFingerprint: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val version: Int = 1,
)

@Serializable
internal data class DraftRetirementFile(
    val path: String,
    val originals: List<String> = emptyList(),
    val version: DraftRetirementVersion? = null,
)

@Serializable
internal data class DraftRetirementDirectory(
    val path: String,
    val originals: List<String> = emptyList(),
    val prunable: Boolean = false,
    val fileKey: String? = null,
)

@Serializable
internal data class DraftRetirementVersion(
    val size: Long,
    val modifiedAt: Long,
    val sha256: String,
    val fileKey: String? = null,
)

@Serializable
internal data class DraftRetirementRoot(val marker: String, val epoch: String)
