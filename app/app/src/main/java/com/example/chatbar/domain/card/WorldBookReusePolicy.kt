package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.WorldBook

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

    internal data class Bindings(val defaultName: String, val ids: Set<String>)

    // A previous import could give the default title to an unnamed book
    // before encountering the literal title. Prove the entire collision
    // group from one card before treating any display name as an edit.
    private fun replayGroup(
        rows: List<WorldBook>, stored: List<WorldBook>, card: Bindings
    ): Map<Int, WorldBook>? {
        fun fits(title: String, name: String) =
            NamePolicy.isSame(title, name) || isCopyName(title, name)

        val group = rows.indices.filter { rows[it].name.isBlank() || fits(card.defaultName, rows[it].name) }
        if (group.none { rows[it].name.isNotBlank() }) return null
        val titles = group.associateWith { rows[it].name.ifBlank { card.defaultName } }
        val bound = stored.filter { book -> book.id in card.ids && titles.values.any { fits(it, book.name) } }
        if (bound.size != group.size) return null

        // Include the effective source/version and all non-generated entry
        // fields. Never reduce either side by earlier allocations to break ties.
        val byPayload = bound.groupBy { it.namePayload() }
        val declarations = rows.groupingBy { it.namePayload() }.eachCount()
        val result = mutableMapOf<Int, WorldBook>()
        for ((index, title) in titles) {
            val payload = rows[index].namePayload()
            if (declarations[payload] != 1) return null
            val match = byPayload[payload]?.singleOrNull() ?: return null
            if (!fits(title, match.name)) return null
            result[index] = match
        }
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
        if (sources.any { it.name.isBlank() } && sources.any { it.name.isNotBlank() }) {
            val cards = if (previousBookIds.isNotEmpty()) listOf(Bindings(fallbackName, previousBookIds))
                else priorPresetBindings
            // Several prior cards may corroborate the same assignment. Never
            // stitch together partial matches from unrelated cards.
            val plan = cards.distinct().mapNotNull { replayGroup(effective, original, it) }
                .distinct().singleOrNull()
            if (plan != null) {
                val compatible = plan.all { (i, book) ->
                    when {
                        selected[i] != null -> selected[i]?.id == book.id
                        proposed[i] != null -> false
                        else -> book.id !in taken
                    }
                }
                if (compatible) reserve { plan[it] }
            }
        }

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
            if (sources[i].declaredKey() != null) null
            else nameFallback(sources[i], original, sources, taken, presetKey, presetVersion)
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
