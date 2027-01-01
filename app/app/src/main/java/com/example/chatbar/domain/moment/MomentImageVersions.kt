package com.example.chatbar.domain.moment

import com.example.chatbar.data.local.entity.MomentImageVersion
import com.example.chatbar.data.local.entity.MomentPost
import java.util.UUID

/** Current fields remain the selected image; old posts are lifted without changing their originals. */
object MomentImageVersions {
    /** Only legacy no-image spellings are equivalent; real paths are never trimmed or resolved. */
    fun imagePathOrNull(path: String?): String? = path?.takeIf(String::isNotBlank)
    fun currentImagePath(post: MomentPost): String? = imagePathOrNull(post.imagePath)

    fun retained(post: MomentPost): List<MomentImageVersion> {
        val current = currentImagePath(post) ?: return post.imageVersions
        if (post.imageVersions.any { it.imagePath == current }) return post.imageVersions
        return post.imageVersions + MomentImageVersion("legacy:${post.id}", current, post.imagePrompt, post.generatedImageMetadata)
    }

    fun append(post: MomentPost, path: String, prompt: String, metadata: com.example.chatbar.data.local.entity.GeneratedImageMetadata?): MomentPost {
        require(path.isNotBlank())
        val version = MomentImageVersion(UUID.randomUUID().toString(), path, prompt, metadata)
        return select(post.copy(imageVersions = retained(post) + version), version.id)
    }

    fun select(post: MomentPost, versionId: String): MomentPost {
        val versions = retained(post)
        val selected = versions.firstOrNull { it.id == versionId } ?: error("朋友圈图片版本不存在")
        return withSelection(post, versions, selected)
    }

    fun removeCurrent(post: MomentPost, expected: MomentImageVersion): MomentPost {
        val versions = retained(post)
        require(!post.isPlaceholder && currentImagePath(post) == expected.imagePath &&
            versions.singleOrNull { it.id == expected.id } == expected &&
            versions.count { it.imagePath == expected.imagePath } == 1
        ) { "朋友圈图片已变化，请重新选择" }
        require(versions.size > 1) { "至少保留一张图片" }
        val index = versions.indexOf(expected)
        val remaining = versions.toMutableList().apply { removeAt(index) }
        // select() would lift the removed current path back into the list as a legacy image.
        val next = remaining[index.coerceAtMost(remaining.lastIndex)]
        require(next.imagePath.isNotBlank()) { "相邻图片路径无效，无法删除" }
        return withSelection(post, remaining, next)
    }

    private fun withSelection(
        post: MomentPost,
        versions: List<MomentImageVersion>,
        selected: MomentImageVersion
    ): MomentPost {
        return post.copy(imagePath = selected.imagePath, imagePrompt = selected.imagePrompt,
            generatedImageMetadata = selected.generatedImageMetadata, imageVersions = versions)
    }
}
