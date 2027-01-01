package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.WorldBook

internal class WorldBookBindingConflict : IllegalStateException(
    "无法确认同名世界书的原绑定。未覆盖角色卡，请核对绑定或选择创建新卡。"
)

object WorldBookReusePolicy {
    // Only catalog supplements are unique by source. Explicit books are
    // compared by payload later, alongside any legacy inline declaration.
    internal fun supplementDependencies(explicit: List<WorldBook>, catalog: List<WorldBook>): List<WorldBook> {
        fun identity(book: WorldBook): Pair<Boolean, String> {
            val key = book.declaredKey()
            return (key != null) to (key ?: book.id)
        }
        val seen = explicit.mapTo(mutableSetOf(), ::identity)
        return explicit + catalog.filter { seen.add(identity(it)) }
    }

    private fun WorldBook.identity(fallbackName: String): WorldBook {
        val key = declaredKey()
        return copy(
            name = NamePolicy.normalize(name.ifBlank { fallbackName }),
            entries = entries.map { it.copy(id = "") },
            sourcePresetKey = key,
            sourcePresetVersion = sourcePresetVersion.takeIf { key != null },
            createdAt = 0, updatedAt = 0
        )
    }

    // An interrupted migration may already have filled the name, the source, or both.
    internal fun matchesMigration(
        existing: WorldBook, raw: WorldBook, stored: WorldBook, fallbackName: String
    ): Boolean {
        if (existing.id.isBlank() || existing.id != raw.id) return false
        // Compare both aliases with this card's default, never an arbitrary inline title.
        val identity = existing.identity(fallbackName)
        return listOf(raw, stored).any { declaration ->
            existing.sourcePresetVersion == declaration.sourcePresetVersion &&
                identity == declaration.identity(fallbackName)
        }
    }

    // Fold aliases before allocation, retaining the explicitly sourced representative
    // in the first position. Never infer a shared book ID from title or text.
    internal fun packagedDependencies(
        books: List<WorldBook>, embedded: WorldBook?, presetKey: String? = null,
        presetVersion: Int? = null, fallbackName: String = "",
        localBindings: Map<String, WorldBook> = emptyMap()
    ): List<WorldBook> {
        val positions = mutableMapOf<WorldBook, Int>()
        val result = mutableListOf<WorldBook>()
        for (raw in books + listOfNotNull(embedded)) {
            if (raw.id.isBlank()) {
                result += raw
                continue
            }
            val effective = importSource(raw, presetKey, presetVersion)
            val identity = effective.identity(fallbackName)
            val index = positions.getOrPut(identity) { result.size }
            if (index == result.size) {
                result += raw
            } else {
                // Keep the independent facts provided by either alias. A generated
                // display name must not replace a real title on the next import.
                val first = result[index]
                // duplicate() records the actual bound object before the inline alias.
                // Filling its blank title with copy() would discard that witness.
                if (localBindings[first.id] === first) continue
                val owner = if (first.declaredKey() == null && raw.declaredKey() != null) raw else first
                val title = first.name.ifBlank { raw.name }
                result[index] = if (owner.name == title) owner else owner.copy(name = title)
            }
        }
        return result
    }

    fun findReusable(source: WorldBook, existing: Iterable<WorldBook>): WorldBook? =
        reusablePackagedDependencies(listOf(source), existing.toList()).single()

    internal data class Bindings(
        val defaultName: String, val ids: Set<String>, val packageDefault: String? = null
    )

    internal fun presetBindings(name: String, packageName: String, ids: Set<String>): Bindings {
        // Renaming a card to "Demo (2)" changes the generated book's title,
        // not the literal title in the package. The alias only selects rows.
        val alias = if (isCopyName(packageName, name)) "$packageName 世界书" else null
        return Bindings("$name 世界书", ids, alias)
    }

    // Only rows which compete for a generated title in the same effective
    // source and version may invalidate one another's replay.
    private data class Collision(
        val rows: List<Int>, val bound: List<WorldBook>, val held: Map<Int, WorldBook>
    )

    private fun WorldBook.origin() = declaredKey()?.let { it to sourcePresetVersion }

    private fun fits(title: String, name: String) =
        NamePolicy.isSame(title, name) || isCopyName(title, name)

    private fun collisions(
        rows: List<WorldBook>, stored: List<WorldBook>, card: Bindings, anchors: Array<WorldBook?>
    ): List<Collision> {
        val family = rows.indices.filter { i ->
            val name = rows[i].name
            name.isBlank() || fits(card.defaultName, name) ||
                (card.packageDefault != null && fits(card.packageDefault, name))
        }
        // Generated and literal titles compete across the card. Only after
        // identifying that collision do we check ownership per source/version.
        // A side with just one row can still have a unique prior binding.
        if (family.none { rows[it].name.isBlank() } || family.none { rows[it].name.isNotBlank() }) {
            return emptyList()
        }
        // Only a settled identity on this card carries its stored version.
        // An omitted version on any other declaration remains unspecified.
        val owned = family.mapNotNull { i ->
            anchors[i]?.takeIf { it.id in card.ids }?.let { i to it }
        }.toMap()
        return family.groupBy { (owned[it] ?: rows[it]).origin() }.map { (origin, indices) ->
            val titles = indices.map { rows[it].name.ifBlank { card.defaultName } }
            val held = indices.mapNotNull { i -> owned[i]?.let { i to it } }.toMap()
            val fixed = held.values.mapTo(mutableSetOf()) { it.id }
            val bound = stored.filter { book ->
                book.id in card.ids && book.origin() == origin &&
                    (book.id in fixed || titles.any { fits(it, book.name) })
            }
            Collision(indices, bound, held)
        }
    }

    // An explicit binding already proves its identity even after an edit.
    // Other rows must still be unique in both original sets, not just among
    // the leftovers after removing anchors.
    private fun replayGroup(
        rows: List<WorldBook>, group: Collision, defaultName: String, anchors: Array<WorldBook?>
    ): Map<Int, WorldBook>? {
        if (group.bound.size != group.rows.size) return null
        val byPayload = group.bound.groupBy { it.namePayload() }
        val declarations = rows.groupingBy { it.namePayload() }.eachCount()
        val result = mutableMapOf<Int, WorldBook>()
        for (index in group.rows) {
            val anchor = anchors[index]
            if (anchor != null) {
                if (index !in group.held) return null
                result[index] = anchor
                continue
            }
            val payload = rows[index].namePayload()
            if (declarations[payload] != 1) return null
            val match = byPayload[payload]?.singleOrNull() ?: return null
            if (!fits(rows[index].name.ifBlank { defaultName }, match.name)) return null
            result[index] = match
        }
        if (result.values.distinctBy { it.id }.size != result.size) return null
        return result
    }

    // Choose all existing bindings before materializing new books. Stronger
    // declared identity/source matches are protected from weaker name matching.
    internal fun reusablePackagedDependencies(
        sources: List<WorldBook>,
        existing: List<WorldBook>,
        localBindings: Map<String, WorldBook> = emptyMap(),
        presetKey: String? = null,
        presetVersion: Int? = null,
        fallbackName: String = "",
        previousBookIds: Set<String> = emptySet(),
        priorPresetBindings: List<Bindings> = emptyList()
    ): List<WorldBook?> {
        val original = existing.toList()
        val selected = arrayOfNulls<WorldBook>(sources.size)
        val taken = mutableSetOf<String>()
        // Only duplicate() can supply the very object read from a bound local file.
        // An embedded or imported descriptor with the same ID is not sufficient.
        sources.forEachIndexed { index, book ->
            if (localBindings[book.id] === book && taken.add(book.id)) {
                selected[index] = book
            }
        }
        val proposed = sources.map { source ->
            if (source.id in taken) null else declaredIdentity(source, original)
        }
        proposed.indices.filter { proposed[it] != null }.groupBy { proposed[it]!!.id }
            .forEach { (id, claimants) ->
                // Even a contested identity is unavailable to weaker fallback.
                taken += id
                val specific = claimants.filter { sources[it].sourcePresetVersion != null }
                val owner = (if (specific.isNotEmpty()) specific else claimants).singleOrNull()
                if (owner != null) selected[owner] = proposed[owner]
            }
        val effective = sources.map { importSource(it, presetKey, presetVersion) }
        val boundIds = selected.mapNotNullTo(mutableSetOf()) { it?.id }
        // Each pass sees a frozen set. Competing proposals never win by iteration order.
        fun reserve(propose: (Int) -> WorldBook?) {
            val claims = sources.indices.filter { selected[it] == null }
                .mapNotNull { i -> propose(i)?.takeUnless { it.id in taken }?.let { i to it } }
            claims.groupBy { it.second.id }.forEach { (id, group) ->
                taken += id
                group.singleOrNull()?.let { (index, book) -> selected[index] = book }
            }
        }

        val priorPresetBookIds = priorPresetBindings.flatMapTo(mutableSetOf()) { it.ids }
        val anchors = selected.copyOf()
        val cards = when {
            sources.none { it.name.isBlank() } || sources.none { it.name.isNotBlank() } -> emptyList()
            previousBookIds.isNotEmpty() -> listOf(Bindings(fallbackName, previousBookIds))
            else -> priorPresetBindings.distinct()
        }
        val priorGroups = cards.associateWith { collisions(effective, original, it, anchors) }
        // Plan each source independently, but never piece together a collision
        // group from different cards. An unresolved strong claim stays reserved.
        val plans = priorGroups.flatMap { (card, groups) ->
            val verified = groups.mapNotNull { group ->
                replayGroup(effective, group, card.defaultName, anchors)?.takeIf { plan ->
                    plan.all { (i, book) ->
                        anchors[i]?.id == book.id || (proposed[i] == null && book.id !in taken)
                    }
                }
            }
            // A collision in the new package does not prove that the old card
            // owned both sides. Require two verified, distinct bindings on this
            // one card before pooling any replay proposals across preset copies.
            // A weak group can be incomplete without invalidating an already
            // selected member. Neither a contested ID nor later fallback counts.
            val members = buildMap<Int, WorldBook> {
                groups.forEach { putAll(it.held) }
                verified.forEach { putAll(it) }
            }
            val (blank, named) = members.entries.partition { effective[it.key].name.isBlank() }
            if (blank.any { a -> named.any { b -> a.value.id != b.value.id } }) verified else emptyList()
        }
        val replay = plans.groupBy { it.keys }.values.mapNotNull { it.distinct().singleOrNull() }
        reserve { index -> replay.singleOrNull { index in it }?.get(index) }

        // Titles live in a source/version group. A suffix is competing evidence
        // only if that sibling could have produced this row at materialization.
        fun WorldBook.sameOrigin(other: WorldBook) =
            declaredKey() == other.declaredKey() && sourcePresetVersion == other.sourcePresetVersion

        fun titleOwner(row: WorldBook, allowEdit: Boolean): WorldBook? {
            if (row.declaredKey() == null || row.name.isBlank()) return null
            val payload = row.importPayload()
            fun compatible(other: WorldBook) = row.sameOrigin(other) &&
                (allowEdit || other.importPayload() == payload)
            fun matches(other: WorldBook) = NamePolicy.isSame(other.name, row.name) && compatible(other)
            if (effective.count(::matches) != 1) return null
            return original.singleOrNull(::matches)
        }

        // Resolve base titles before their possible copies. A declaration that
        // already owns its distinct original cannot also explain a suffix.
        // Keep both uniqueness checks over the full, unfiltered sets.
        val titleOrder = effective.indices.sortedBy { NamePolicy.normalize(effective[it].name).length }
        fun reserveTitles(allowEdit: Boolean, candidate: (Int) -> WorldBook?) {
            // A settled binding survives a local rename or edit. Carry only
            // actual assignments, never the IDs blocked by contested claims.
            val owners = selected.copyOf()
            for (i in titleOrder) {
                if (owners[i] != null) continue
                val row = effective[i]
                val match = candidate(i) ?: continue
                if (match.id in taken) continue
                val contested = effective.indices.any { j ->
                    val base = effective[j]
                    row.sameOrigin(base) && isCopyName(base.name, row.name) &&
                        (allowEdit || base.importPayload() == row.importPayload()) &&
                        (owners[j] == null || owners[j]?.id == match.id)
                }
                if (!contested) owners[i] = match
            }
            reserve { owners[it] }
        }
        reserveTitles(allowEdit = false) { i -> titleOwner(effective[i], allowEdit = false) }

        // Keep the whole claim, not just the book ID. While the base title is
        // unresolved, neither end may be assigned by a weaker match.
        val editClaims = mutableMapOf<Int, WorldBook>()
        if (previousBookIds.isNotEmpty() || priorPresetBookIds.isNotEmpty()) {
            for (i in effective.indices) {
                if (selected[i] != null) continue
                val owner = titleOwner(effective[i], allowEdit = true) ?: continue
                if (owner.id !in taken && (owner.id in previousBookIds || owner.id in priorPresetBookIds)) {
                    editClaims[i] = owner
                }
            }
        }
        val editIds = editClaims.values.mapTo(mutableSetOf()) { it.id }
        fun reserveWeak(propose: (Int) -> WorldBook?) {
            reserve { i ->
                if (i in editClaims) null else propose(i)?.takeUnless { it.id in editIds }
            }
        }

        // Inheritance alone supplies neither an ID nor permission to ignore payload.
        reserveWeak { i ->
            if (sources[i].declaredKey() != null || effective[i].declaredKey() == null) null
            else nameFallback(sources[i], original, sources, taken, presetKey, presetVersion)
                ?.takeIf { it.namePayload() == effective[i].namePayload() }
        }
        reserveTitles(allowEdit = true) { editClaims[it] }
        if (editClaims.keys.any { selected[it] == null }) {
            // Resolve renamed bases from the full group before reconsidering
            // numbered titles. An unbound identical copy cannot claim an edit.
            reserveWeak { i ->
                val row = effective[i]
                if (row.declaredKey() == null) return@reserveWeak null
                val payload = row.importPayload()
                if (effective.count { it.importPayload() == payload } != 1) return@reserveWeak null
                original.singleOrNull { it.importPayload() == payload }?.takeIf {
                    sources[i].declaredKey() != null || it.id in previousBookIds || it.id in priorPresetBookIds
                }
            }
            reserveTitles(allowEdit = true) { editClaims[it] }
        }
        reserveWeak { i ->
            if (sources[i].declaredKey() == null) null
            else declaredFallback(sources[i], original, effective, taken, boundIds)
        }
        reserveWeak { i ->
            val row = effective[i]
            if (sources[i].declaredKey() != null) return@reserveWeak null
            // Reserve a previously bound numbered original before a weak payload match
            // can select an unbound copy that still contains its pre-edit text.
            if (previousBookIds.isNotEmpty() && row.declaredKey() == null &&
                effective.any { isCopyName(it.name, row.name) } &&
                original.any { it.id in previousBookIds && it.declaredKey() == null &&
                    NamePolicy.isSame(it.name, row.name) && it.id !in taken }
            ) return@reserveWeak null
            nameFallback(sources[i], original, sources, taken, presetKey, presetVersion)
        }
        // A literal numbered title can be a separate, locally edited book. Require the
        // original card to own both titles, with the base already settled on a different ID.
        if (previousBookIds.isNotEmpty()) {
            for (i in titleOrder) {
                val row = effective[i]
                if (selected[i] != null || row.declaredKey() != null || row.name.isBlank()) continue
                val bases = effective.indices.filter { isCopyName(effective[it].name, row.name) }
                if (bases.isEmpty()) continue
                val sameTitle = original.filter { NamePolicy.isSame(it.name, row.name) }
                val prior = sameTitle.filter { it.id in previousBookIds && it.declaredKey() == null && it.id !in taken }
                if (prior.isEmpty()) continue
                val owner = prior.singleOrNull() ?: throw WorldBookBindingConflict()
                val base = bases.singleOrNull()?.let { selected[it] }
                if (sameTitle.size != 1 || effective.count { NamePolicy.isSame(it.name, row.name) } != 1 ||
                    base == null || base.id !in previousBookIds || base.id == owner.id ||
                    !NamePolicy.isSame(base.name, effective[bases.single()].name)
                ) throw WorldBookBindingConflict()
                selected[i] = owner
                taken += owner.id
            }
        }
        // A generated title is weaker than a real title, even when the latter
        // looks like a default or its numbered copy. Only a settled assignment
        // can remove an alternative; contested and pending IDs do not prove one.
        if (previousBookIds.isNotEmpty() && fallbackName.isNotBlank() && sources.any { it.name.isBlank() }) {
            val assigned = selected.mapNotNullTo(mutableSetOf()) { it?.id }
            reserveWeak { i ->
                if (sources[i].name.isNotBlank()) return@reserveWeak null
                val payload = effective[i].namePayload()
                val claims = sources.indices.count {
                    sources[it].name.isBlank() && effective[it].namePayload() == payload
                }
                if (claims != 1) return@reserveWeak null
                original.singleOrNull {
                    it.id in previousBookIds && it.id !in assigned && it.namePayload() == payload &&
                        (NamePolicy.isSame(it.name, fallbackName) || isCopyName(fallbackName, it.name))
                }
            }
        }
        // On overwrite, never silently drop a previously bound member of a
        // colliding family to make room for an unproven replacement. An
        // explicit replacement or a smaller package can intentionally remove it.
        if (previousBookIds.isNotEmpty()) {
            // A generated title and a literal title can compete across source groups.
            // Checking only groups of size >= 2 misses two singletons swapping owners.
            for (groups in priorGroups.values) {
                if (groups.size < 2) continue
                val family = groups.flatMapTo(mutableSetOf()) { it.rows }
                // A rename can hide a former owner from the title-based groups.
                // Discount unrelated bindings that other package rows already retained.
                val otherIds = selected.indices.filterNot { it in family }.mapNotNull { selected[it]?.id }.toSet()
                val remaining = previousBookIds - otherIds
                val oldIds = groups.flatMap { it.bound }.mapTo(mutableSetOf()) { it.id }
                if (family.size == remaining.size) oldIds.addAll(remaining)
                if (oldIds.size >= 2 && family.size >= oldIds.size &&
                    family.any { anchors[it] == null } &&
                    !family.mapNotNull { selected[it]?.id }.containsAll(oldIds)
                ) throw WorldBookBindingConflict()
            }
            for (group in priorGroups.values.flatten()) {
                if (group.bound.size < 2 || group.rows.size < group.bound.size ||
                    group.rows.all { anchors[it] != null }) continue
                val kept = group.rows.mapNotNullTo(mutableSetOf()) { selected[it]?.id }
                if (group.bound.any { it.id !in kept }) throw WorldBookBindingConflict()
            }
        }
        return selected.toList()
    }

    private fun declaredIdentity(source: WorldBook, original: List<WorldBook>): WorldBook? {
        val key = source.declaredKey() ?: return null
        return original.singleOrNull { it.id == source.id && it.declaredKey() == key &&
            (source.sourcePresetVersion == null || it.sourcePresetVersion == source.sourcePresetVersion)
        }
    }

    private fun declaredFallback(
        source: WorldBook,
        original: List<WorldBook>,
        requested: List<WorldBook>,
        taken: Set<String>,
        boundIds: Set<String>
    ): WorldBook? {
        val key = source.declaredKey() ?: return null
        val allMatches = original.filter { it.declaredKey() == key }
        val requests = requested.filter { it.declaredKey() == key }
        val available = allMatches.filterNot { it.id in taken }
        // Local-edit compatibility depends on the original stored set, never
        // on a set reduced by another selection or enlarged by materialization.
        if (allMatches.size == 1 && requests.size == 1) return available.singleOrNull()
        val version = source.sourcePresetVersion
        val sameVersion = requests.filter { it.sourcePresetVersion == version }
        val stored = allMatches.filter { it.sourcePresetVersion == version }
        // With competing declarations, absence of a version is not enough
        // to claim a local row. Require a unique unversioned payload below.
        if (version != null && sameVersion.size == 1) {
            // A single requested book may still have multiple local siblings.
            stored.singleOrNull()?.takeUnless { it.id in taken }?.let { return it }
        }

        // Import regenerates ids and timestamps and may rename a colliding title.
        // Keep request-side uniqueness, even when one request already has a binding.
        val payload = source.importPayload()
        if (sameVersion.count { it.importPayload() == payload } != 1) return null
        return stored.singleOrNull { it.id !in boundIds && it.importPayload() == payload }?.takeUnless { it.id in taken }
    }

    private fun WorldBook.importPayload() = copy(
        id = "", name = "", entries = entries.map { it.copy(id = "") },
        createdAt = 0, updatedAt = 0
    )

    // Match the pair written on import without promoting a name to an identity claim.
    internal fun importSource(book: WorldBook, presetKey: String?, presetVersion: Int?): WorldBook =
        if (book.declaredKey() != null) book else book.copy(
            sourcePresetKey = presetKey?.takeIf { it.isNotBlank() },
            sourcePresetVersion = presetVersion
        )

    private fun nameFallback(
        source: WorldBook,
        original: List<WorldBook>,
        requested: List<WorldBook>,
        taken: Set<String>,
        presetKey: String?,
        presetVersion: Int?
    ): WorldBook? {
        val name = source.name.takeIf { it.isNotBlank() } ?: return null
        val sameName = requested.filter { it.declaredKey() == null && NamePolicy.isSame(it.name, name) }
        val effective = importSource(source, presetKey, presetVersion)
        val exact = original.filter { NamePolicy.isSame(it.name, name) }
        if (exact.size > 1) return null
        val local = exact.singleOrNull()
        // A package sibling may have generated this suffix even if the book
        // occupying its base name has since been renamed.
        val possibleCopy = requested.any { isCopyName(it.name, name) }
        if (local != null && sameName.size == 1 && local.id !in taken && !possibleCopy &&
            (effective.declaredKey() == null || (local.declaredKey() == effective.declaredKey() &&
                local.sourcePresetVersion == effective.sourcePresetVersion))
        ) return local

        // A contested name or suffix alone is not identity. Require one matching
        // declaration and one matching book, independent of import order.
        val payload = effective.namePayload()
        if (sameName.count { importSource(it, presetKey, presetVersion).namePayload() == payload } != 1) return null
        return original.singleOrNull { candidate ->
            val eligible = candidate.id == local?.id || (isCopyName(name, candidate.name) &&
                requested.none { NamePolicy.isSame(it.name, candidate.name) })
            eligible && candidate.namePayload() == payload
        }?.takeUnless { it.id in taken }
    }

    // Match the unkeyed representation written on import. A version is only
    // meaningful with a declared source. Keep keyed candidates distinct.
    private fun WorldBook.namePayload(): WorldBook {
        val payload = importPayload()
        return if (declaredKey() == null) payload.copy(sourcePresetKey = null, sourcePresetVersion = null)
        else payload
    }

    private fun isCopyName(base: String, candidate: String): Boolean {
        val name = NamePolicy.normalize(candidate)
        val prefix = NamePolicy.normalize(base) + " ("
        if (!name.startsWith(prefix, ignoreCase = true) || !name.endsWith(")")) return false
        val suffix = name.substring(prefix.length, name.lastIndex)
        val index = suffix.toIntOrNull() ?: return false
        return index >= 2 && suffix == index.toString()
    }

    private fun WorldBook.declaredKey(): String? = sourcePresetKey?.takeIf { it.isNotBlank() }
}
