package com.atleta.demo.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BuildRevisionHeaderFilterTest {

    @Test
    void publishesOnlyValidCommitSha() throws Exception {
        var sha = "ABCDEF0123456789ABCDEF0123456789ABCDEF01";
        var response = new MockHttpServletResponse();
        new BuildRevisionHeaderFilter(sha).doFilter(
                new MockHttpServletRequest(), response, new MockFilterChain());
        assertEquals(sha.toLowerCase(java.util.Locale.ROOT),
                response.getHeader("X-Atleta-Build-Revision"));
    }

    @Test
    void omitsMissingOrMalformedRevision() throws Exception {
        for (String revision : new String[]{"", "not-a-commit", "abc\r\nInjected: value"}) {
            var response = new MockHttpServletResponse();
            new BuildRevisionHeaderFilter(revision).doFilter(
                    new MockHttpServletRequest(), response, new MockFilterChain());
            assertNull(response.getHeader("X-Atleta-Build-Revision"));
        }
    }
}
