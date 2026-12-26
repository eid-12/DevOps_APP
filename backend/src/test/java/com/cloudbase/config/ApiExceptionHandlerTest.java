package com.cloudbase.config;

import com.cloudbase.dto.ApiError;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;


import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void springClientErrorsKeepTheir4xxStatus() {
        assertEquals(404, handler.handleGeneric(new NoResourceFoundException(HttpMethod.GET, "api/nope")).getStatusCode().value());
        assertEquals(405, handler.handleGeneric(new HttpRequestMethodNotSupportedException("DELETE")).getStatusCode().value());
        assertEquals(415, handler.handleGeneric(new HttpMediaTypeNotSupportedException("text/plain")).getStatusCode().value());
    }

    @Test
    void malformedJsonIs400NotInternalError() {
        ResponseEntity<ApiError> res = handler.handleUnreadableRequest(
                new HttpMessageNotReadableException("bad json", new MockHttpInputMessage(new byte[0])));
        assertEquals(400, res.getStatusCode().value());
        assertEquals("bad_request", res.getBody().error());
    }

    @Test
    void unexpectedErrorsStay500WithoutLeakingDetails() {
        ResponseEntity<ApiError> res = handler.handleGeneric(new IllegalStateException("db password=secret"));
        assertEquals(500, res.getStatusCode().value());
        assertEquals("An unexpected error occurred", res.getBody().message());
    }

    @Test
    void validatorMessagesReachTheUserButJdkInternalsDoNot() {
        String ours = "Invalid image name: use a Docker reference like nginx:1.27 or org/app:v1";
        assertEquals(ours, handler.handleIllegalArgument(new IllegalArgumentException(ours)).getBody().message());
        assertEquals("Bad request", handler.handleIllegalArgument(new IllegalArgumentException(
                "No enum constant com.cloudbase.model.DatabaseType.ORACLE")).getBody().message());
        assertEquals("Bad request", handler.handleIllegalArgument(new IllegalArgumentException(
                "Cannot deserialize value of type `java.util.Map` from Array")).getBody().message());
    }
}
