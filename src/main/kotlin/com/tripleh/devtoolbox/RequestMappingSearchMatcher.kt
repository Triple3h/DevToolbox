package com.tripleh.devtoolbox

/**
 * Strict, relevance-ranked matcher for REST request mappings.
 *
 * Replaces IntelliJ's fuzzy `NameUtil.buildMatcher("*$pattern")` which matched scattered
 * characters (e.g. `/js` matching `/yzy/message/job/send`).
 *
 * Query syntax:
 * - Optional leading HTTP method (`GET`, `POST`, `PUT`, `DELETE`, `PATCH`, `HEAD`, `OPTIONS`)
 * - Space-separated tokens combined with AND semantics
 * - Each token must match as a contiguous case-insensitive substring
 *
 * Ranking tiers (lower is better):
 * - 0: exact path match
 * - 1: path prefix match
 * - 2: path segment prefix match (e.g. `jas` -> `/jasypt/encrypt`)
 * - 3: single contiguous substring in path
 * - 4: all tokens match inside path
 * - 5: match involves controller/method location or summary
 */
object RequestMappingSearchMatcher {

    private val HTTP_METHODS = setOf("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS")

    data class ParsedQuery(
        val raw: String,
        val method: String?,
        val tokens: List<String>,
    ) {
        val isEmpty: Boolean get() = method == null && tokens.isEmpty()
    }

    data class MatchScore(
        val tier: Int,
        val firstMatchIndex: Int,
        val pathLength: Int,
        val method: String,
        val path: String,
        val location: String,
    ) : Comparable<MatchScore> {
        override fun compareTo(other: MatchScore): Int {
            tier.compareTo(other.tier).let { if (it != 0) return it }
            firstMatchIndex.compareTo(other.firstMatchIndex).let { if (it != 0) return it }
            pathLength.compareTo(other.pathLength).let { if (it != 0) return it }
            path.compareTo(other.path, ignoreCase = true).let { if (it != 0) return it }
            method.compareTo(other.method).let { if (it != 0) return it }
            return location.compareTo(other.location, ignoreCase = true)
        }
    }

    fun parseQuery(raw: String): ParsedQuery {
        val parts = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ParsedQuery(raw, null, emptyList())
        val firstUpper = parts.first().uppercase()
        return if (firstUpper in HTTP_METHODS) {
            ParsedQuery(raw, firstUpper, parts.drop(1).map { it.lowercase() })
        } else {
            ParsedQuery(raw, null, parts.map { it.lowercase() })
        }
    }

    fun match(
        query: ParsedQuery,
        method: String,
        path: String,
        location: String = "",
        summary: String = "",
    ): MatchScore? {
        val upperMethod = method.uppercase()
        if (query.method != null && upperMethod != query.method) return null

        val lowerPath = path.lowercase()
        val lowerLocation = location.lowercase()
        val lowerSummary = summary.lowercase()

        if (query.tokens.isEmpty()) {
            return MatchScore(
                tier = 0,
                firstMatchIndex = 0,
                pathLength = path.length,
                method = upperMethod,
                path = path,
                location = location,
            )
        }

        // Fast path: single token
        if (query.tokens.size == 1) {
            val token = query.tokens[0]
            if (token == "/") {
                return MatchScore(1, 0, path.length, upperMethod, path, location)
            }
            val pathIdx = lowerPath.indexOf(token)
            if (pathIdx >= 0) {
                val tier = computeSingleTokenPathTier(lowerPath, token, pathIdx)
                return MatchScore(tier, pathIdx, path.length, upperMethod, path, location)
            }
            val locIdx = lowerLocation.indexOf(token)
            if (locIdx >= 0) {
                return MatchScore(5, locIdx, path.length, upperMethod, path, location)
            }
            val sumIdx = lowerSummary.indexOf(token)
            if (sumIdx >= 0) {
                return MatchScore(5, 1000 + sumIdx, path.length, upperMethod, path, location)
            }
            return null
        }

        // Multi-token AND match
        var allInPath = true
        var firstIdx = Int.MAX_VALUE
        for (token in query.tokens) {
            val pathIdx = lowerPath.indexOf(token)
            if (pathIdx >= 0) {
                if (pathIdx < firstIdx) firstIdx = pathIdx
                continue
            }
            allInPath = false
            val locIdx = lowerLocation.indexOf(token)
            if (locIdx >= 0) {
                if (firstIdx == Int.MAX_VALUE) firstIdx = locIdx
                continue
            }
            val sumIdx = lowerSummary.indexOf(token)
            if (sumIdx >= 0) {
                if (firstIdx == Int.MAX_VALUE) firstIdx = 1000 + sumIdx
                continue
            }
            return null
        }

        val tier = if (allInPath) 4 else 5
        return MatchScore(
            tier = tier,
            firstMatchIndex = if (firstIdx == Int.MAX_VALUE) 0 else firstIdx,
            pathLength = path.length,
            method = upperMethod,
            path = path,
            location = location,
        )
    }

    /**
     * Returns merged, sorted contiguous character ranges inside [text] matching any of [tokens]
     * (case-insensitive). Used by cell renderers to highlight exact substring matches.
     */
    fun highlightRanges(text: String, tokens: List<String>): List<IntRange> {
        if (text.isEmpty() || tokens.isEmpty()) return emptyList()
        val lower = text.lowercase()
        val ranges = mutableListOf<IntRange>()
        for (token in tokens) {
            if (token.isEmpty()) continue
            val idx = lower.indexOf(token)
            if (idx >= 0) {
                ranges += idx until (idx + token.length)
            }
        }
        if (ranges.size <= 1) return ranges
        ranges.sortBy { it.first }
        val merged = mutableListOf<IntRange>()
        for (range in ranges) {
            val prev = merged.lastOrNull()
            if (prev != null && range.first <= prev.last + 1) {
                merged[merged.lastIndex] = prev.first..maxOf(prev.last, range.last)
            } else {
                merged += range
            }
        }
        return merged
    }

    private fun computeSingleTokenPathTier(lowerPath: String, token: String, idx: Int): Int {
        val normPath = lowerPath.trimStart('/')
        val normToken = token.trimStart('/')
        return when {
            lowerPath == token || (normToken.isNotEmpty() && normPath == normToken) -> 0
            idx == 0 || (idx == 1 && lowerPath.startsWith("/") && !token.startsWith("/")) -> 1
            lowerPath[idx - 1] == '/' || (token.startsWith("/") && idx >= 0) -> 2
            else -> 3
        }
    }
}
