package com.tripleh.devtoolbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestMappingSearchMatcherTest {

    @Test
    fun slashJsDoesNotFuzzyMatchScatteredCharacters() {
        val query = RequestMappingSearchMatcher.parseQuery("/js")
        assertNull(
            RequestMappingSearchMatcher.match(query, "GET", "/yzy/message/job/send", "YzyMessageJobController.send")
        )
        assertNotNull(
            RequestMappingSearchMatcher.match(query, "GET", "/js/hello", "JsController.hello")
        )
        assertNotNull(
            RequestMappingSearchMatcher.match(query, "GET", "/api/js/config", "ConfigController.js")
        )
    }

    @Test
    fun jasMatchesJasyptEncryptAtSegmentBoundary() {
        val query = RequestMappingSearchMatcher.parseQuery("jas")
        val score = RequestMappingSearchMatcher.match(query, "GET", "/jasypt/encrypt", "HealthController.jasyptEncrypt")
        assertNotNull(score)
        assertEquals(1, score!!.tier) // prefix match after leading '/'
    }

    @Test
    fun multiTokenUsesAndSemantics() {
        val query = RequestMappingSearchMatcher.parseQuery("job send")
        assertNotNull(RequestMappingSearchMatcher.match(query, "GET", "/yzy/message/job/send"))
        assertNull(RequestMappingSearchMatcher.match(query, "GET", "/yzy/message/job/list"))
    }

    @Test
    fun methodPrefixFiltersByHttpVerb() {
        val query = RequestMappingSearchMatcher.parseQuery("POST /jasypt")
        assertNull(RequestMappingSearchMatcher.match(query, "GET", "/jasypt/encrypt"))
        assertNotNull(RequestMappingSearchMatcher.match(query, "POST", "/jasypt/encrypt"))
    }

    @Test
    fun rankingPrefersExactThenPrefixThenSegmentThenSubstringThenLocation() {
        val query = RequestMappingSearchMatcher.parseQuery("user")
        val candidates = listOf(
            Triple("GET", "/api/account", "UserController.account"),
            Triple("GET", "/api/v1/myuser/list", "OtherController.list"),
            Triple("GET", "/api/user/list", "OtherController.list"),
            Triple("GET", "/user/profile", "OtherController.profile"),
            Triple("GET", "/user", "OtherController.get"),
        )
        val ranked = candidates
            .mapNotNull { (m, p, l) -> RequestMappingSearchMatcher.match(query, m, p, l)?.let { it to p } }
            .sortedBy { it.first }
            .map { it.second }

        assertEquals(
            listOf("/user", "/user/profile", "/api/user/list", "/api/v1/myuser/list", "/api/account"),
            ranked
        )
    }

    @Test
    fun highlightRangesReturnsExactMergedSubstrings() {
        val ranges = RequestMappingSearchMatcher.highlightRanges("/yzy/message/job/send", listOf("job", "send"))
        assertEquals(listOf(13..15, 17..20), ranges)
        assertTrue(RequestMappingSearchMatcher.highlightRanges("/yzy/message/job/send", listOf("/js")).isEmpty())
    }
}
