package com.contentaiops.platform.interfaces.rest.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.common.context.RequestContext;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

class ApiExceptionHandlerTest {
    private final ApiExceptionHandler handler = new ApiExceptionHandler(DataSize.ofMegabytes(25));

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

    @Test
    void reportsConfiguredFileSizeLimitOnPayloadTooLarge() {
        RequestContext.set("payload-request-id", "trace-id");
        ApiError error = handler.handleMaxUploadSize(
                        new MaxUploadSizeExceededException(25L * 1024 * 1024), new MockHttpServletRequest())
                .getBody();

        assertEquals(413, error.status());
        assertEquals("FILE_TOO_LARGE", error.title());
        assertEquals("文件大小不能超过 25 MB", error.detail());
    }
}
