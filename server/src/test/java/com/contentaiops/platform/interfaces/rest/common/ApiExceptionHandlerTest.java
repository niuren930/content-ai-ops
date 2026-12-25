package com.contentaiops.platform.interfaces.rest.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.common.context.RequestContext;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ApiExceptionHandlerTest {
    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @AfterEach
    void clearContext() {
        RequestContext.clear();
    }

    @Test
    void usesGeneratedRequestContextIdInErrorBody() {
        RequestContext.set("generated-request-id", "trace-id");
        HttpServletRequest request = new MockHttpServletRequest();

        ApiError error = handler.handleBadRequest(new ApplicationExceptions.BadRequest("bad request"), request)
                .getBody();

        assertEquals("generated-request-id", error.requestId());
        assertEquals("BAD_REQUEST", error.title());
        assertEquals(
                "application/problem+json",
                handler.handleBadRequest(new ApplicationExceptions.BadRequest("bad request"), request)
                        .getHeaders()
                        .getContentType()
                        .toString());
    }
}
