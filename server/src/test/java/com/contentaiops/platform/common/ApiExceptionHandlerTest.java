package com.contentaiops.platform.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.contentaiops.platform.application.port.in.RequestContext;
import com.contentaiops.platform.common.api.ApiError;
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

        ApiError error = handler.handleBadRequest(new ApiExceptions.BadRequest("bad request"), request)
                .getBody();

        assertEquals("generated-request-id", error.requestId());
        assertEquals("BAD_REQUEST", error.title());
    }
}
