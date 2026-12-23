package com.config;

import com.lifecycle.ApplicationReadiness;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class DrainingRequestFilterTest {

    @Test
    void rejectsNewWorkButKeepsReadinessAndLivenessRoutesReachable() throws Exception {
        var readiness = new ApplicationReadiness();
        readiness.beginDraining();
        var filter = new DrainingRequestFilter(readiness);

        var request = new MockHttpServletRequest("GET", "/v1/lockers");
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(503, response.getStatus());
        assertEquals("5", response.getHeader("Retry-After"));
        verifyNoInteractions(chain);

        var browserRequest = new MockHttpServletRequest("GET", "/v1/lockers");
        browserRequest.addHeader("Origin", "http://localhost:63342");
        var browserResponse = new MockHttpServletResponse();
        filter.doFilter(browserRequest, browserResponse, mock(FilterChain.class));
        assertEquals("http://localhost:63342",
                browserResponse.getHeader("Access-Control-Allow-Origin"));

        for (String path : new String[]{"/ready", "/health"}) {
            var allowedRequest = new MockHttpServletRequest("GET", path);
            var allowedResponse = new MockHttpServletResponse();
            FilterChain allowedChain = mock(FilterChain.class);

            filter.doFilter(allowedRequest, allowedResponse, allowedChain);

            assertEquals(200, allowedResponse.getStatus());
            verify(allowedChain).doFilter(
                    org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.any());
        }
    }
}
