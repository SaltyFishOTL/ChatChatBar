package com.example.chatbar.ui.imageprompt

import com.example.chatbar.domain.image.NovelAiGenerationHistoryEntry
import com.example.chatbar.domain.image.NovelAiGenerationHistoryImage
import java.util.Calendar
import java.util.TimeZone
import com.example.chatbar.domain.image.NovelAiHistoryFoldType
import com.example.chatbar.domain.image.NovelAiHistoryFolding
import com.example.chatbar.data.repository.NovelAiHistorySummary

data class NovelAiHistoryAlbum(val images: List<NovelAiHistoryImageItem>, val label: String) {
    val cover get() = images.first()
    val key get() = cover.key
}

data class NovelAiHistoryLevel(
    val scope: Set<String>? = null,
    val label: String = "全部历史",
    val searchQuery: String = "",
    val dateFilter: NovelAiHistoryDateFilter? = null,
    val foldEnabled: Boolean = false,
    val foldType: NovelAiHistoryFoldType = NovelAiHistoryFoldType.FULL
)

fun foldHistoryImages(
    images: List<NovelAiHistoryImageItem>,
    type: NovelAiHistoryFoldType?,
    fingerprints: Map<String, NovelAiHistoryFolding.Fingerprint> = emptyMap(),
    checkActive: () -> Unit = {}
): List<NovelAiHistoryAlbum> {
    if (type == null) return images.map {
        checkActive()
        NovelAiHistoryAlbum(listOf(it), "")
    }
    if (type >= NovelAiHistoryFoldType.DAY) {
        val timeZone = TimeZone.getDefault()
        val byDate = linkedMapOf<List<String>, MutableList<NovelAiHistoryImageItem>>()
        val entryDates = hashMapOf<String, List<String>>()
        images.forEach { image ->
            checkActive()
            val date = entryDates.getOrPut(image.entry.id) {
                NovelAiHistoryFolding.dateKey(image.entry.createdAt, type, timeZone)
            }
            byDate.getOrPut(date, ::mutableListOf).add(image)
        }
        return byDate.map { (date, members) -> NovelAiHistoryAlbum(members, date.joinToString("-")) }
    }
    val representatives = mutableListOf<NovelAiHistoryFolding.Fingerprint>()
    val groups = mutableListOf<MutableList<NovelAiHistoryImageItem>>()
    val exact = hashMapOf<String, Int>()
    val candidates = hashMapOf<Pair<Int, Int>, MutableList<Int>>()
    val entryGroups = hashMapOf<String, Int>()
    fun bucket(length: Int): Int = (kotlin.math.ln(length.coerceAtLeast(1).toDouble()) / kotlin.math.ln(1.2)).toInt()
    images.forEach { image ->
        checkActive()
        val group = entryGroups.getOrPut(image.entry.id) {
            val key = fingerprints.getValue(image.entry.id)
            exact.getOrPut(key.hash) {
                val lengthBucket = bucket(key.length)
                var first = Int.MAX_VALUE
                for (neighbor in lengthBucket - 1..lengthBucket + 1) {
                    for (candidate in candidates[key.fieldCount to neighbor].orEmpty()) {
                        checkActive()
                        if (candidate >= first) break
                        if (NovelAiHistoryFolding.matches(representatives[candidate], key, checkActive)) {
                            first = candidate
                            break
                        }
                    }
                }
                if (first != Int.MAX_VALUE) first else representatives.size.also {
                    representatives += key
                    groups.add(mutableListOf())
                    candidates.getOrPut(key.fieldCount to lengthBucket, ::mutableListOf).add(it)
                }
            }
        }
        groups[group].add(image)
    }
    return groups.map { NovelAiHistoryAlbum(it, "${type.label}提示词") }
}

enum class NovelAiHistoryDateGranularity { DAY, MONTH, YEAR }

data class NovelAiHistoryDateFilter(
    val granularity: NovelAiHistoryDateGranularity,
    val year: Int,
    val month: Int? = null,
    val day: Int? = null
)

data class NovelAiHistoryImageItem(
    val entry: NovelAiHistorySummary,
    val image: NovelAiGenerationHistoryImage,
    val batchImageIndex: Int
) {
    constructor(entry: NovelAiGenerationHistoryEntry, image: NovelAiGenerationHistoryImage, batchImageIndex: Int) :
        this(NovelAiHistorySummary.from(entry), image, batchImageIndex)

    val key: String = "${entry.id}\u0000${image.path}"
}

data class NovelAiHistorySelection(
    val keys: List<String> = emptyList(),
    val rangeAnchorKey: String? = null
)

object NovelAiHistorySelectionPolicy {
    fun selectAlbum(
        selection: NovelAiHistorySelection,
        albums: List<NovelAiHistoryAlbum>,
        key: String,
        longPress: Boolean
    ): NovelAiHistorySelection {
        val targetIndex = albums.indexOfFirst { it.key == key }
        if (targetIndex < 0) return selection
        val targetKeys = albums[targetIndex].images.map { it.key }
        val selected = selection.keys.toHashSet()
        val fullySelected = targetKeys.all(selected::contains)
        if (longPress) {
            return if (fullySelected) selection.copy(rangeAnchorKey = key)
            else NovelAiHistorySelection((selection.keys + targetKeys).distinct())
        }
        val anchorIndex = albums.indexOfFirst { it.key == selection.rangeAnchorKey }
        if (anchorIndex >= 0) {
            val rangeKeys = albums.subList(
                minOf(anchorIndex, targetIndex), maxOf(anchorIndex, targetIndex) + 1
            ).flatMap { album -> album.images.map { it.key } }
            return NovelAiHistorySelection((selection.keys + rangeKeys).distinct())
        }
        return NovelAiHistorySelection(
            if (fullySelected) selection.keys - targetKeys.toSet()
            else (selection.keys + targetKeys).distinct()
        )
    }

    fun add(selection: List<String>, key: String): List<String> =
        if (key in selection) selection else selection + key

    fun toggle(selection: List<String>, key: String): List<String> =
        if (key in selection) selection - key else selection + key

    fun retain(selection: List<String>, availableKeys: Set<String>): List<String> =
        selection.filter(availableKeys::contains)
}

object NovelAiHistoryFilterPolicy {
    fun filter(
        entries: List<NovelAiGenerationHistoryEntry>,
        searchQuery: String,
        dateFilter: NovelAiHistoryDateFilter?,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<NovelAiHistoryImageItem> {
        val query = searchQuery.trim()
        return filterSummaries(
            entries.sortedByDescending { it.createdAt }
                .filter { query.isEmpty() || it.matchesPositivePrompt(query) }
                .map(NovelAiHistorySummary::from),
            dateFilter, timeZone = timeZone
        )
    }

    internal fun filterSummaries(
        entries: List<NovelAiHistorySummary>,
        dateFilter: NovelAiHistoryDateFilter?,
        scope: Set<String>? = null,
        timeZone: TimeZone = TimeZone.getDefault(),
        checkActive: () -> Unit = {}
    ): List<NovelAiHistoryImageItem> = buildList {
        entries.forEach { entry ->
            checkActive()
            if (dateFilter == null || dateFilter.matches(entry.createdAt, timeZone)) {
                entry.images.forEachIndexed { index, image ->
                    val item = NovelAiHistoryImageItem(entry, image, index)
                    if (scope == null || item.key in scope) add(item)
                }
            }
        }
    }

    fun dateParts(
        timestamp: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Triple<Int, Int, Int> = Calendar.getInstance(timeZone).run {
        timeInMillis = timestamp
        Triple(
            get(Calendar.YEAR),
            get(Calendar.MONTH) + 1,
            get(Calendar.DAY_OF_MONTH)
        )
    }

    private fun NovelAiGenerationHistoryEntry.matchesPositivePrompt(query: String): Boolean =
        sequenceOf(recipe.stylePrompt, recipe.basePrompt)
            .plus(recipe.characters.asSequence().map { it.prompt })
            .any { prompt -> prompt.contains(query, ignoreCase = true) }

    private fun NovelAiHistoryDateFilter.matches(timestamp: Long, timeZone: TimeZone): Boolean {
        val (actualYear, actualMonth, actualDay) = dateParts(timestamp, timeZone)
        return actualYear == year && when (granularity) {
            NovelAiHistoryDateGranularity.YEAR -> true
            NovelAiHistoryDateGranularity.MONTH -> actualMonth == month
            NovelAiHistoryDateGranularity.DAY -> actualMonth == month && actualDay == day
        }
    }
}

fun NovelAiHistoryDateFilter.displayLabel(): String = when (granularity) {
    NovelAiHistoryDateGranularity.YEAR -> "${year}年"
    NovelAiHistoryDateGranularity.MONTH -> "%04d-%02d".format(year, month ?: 1)
    NovelAiHistoryDateGranularity.DAY -> "%04d-%02d-%02d".format(year, month ?: 1, day ?: 1)
}
