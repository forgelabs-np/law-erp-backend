package com.lawfirm.erp.common.exception;

import com.lawfirm.erp.common.dto.ApiResponse;
import com.lawfirm.erp.common.enums.ApiStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Regression tests: wrong HTTP method on an existing endpoint must return 405
 * (was 500), and an unknown path must return 404 (was 500).
 */
@ExtendWith(MockitoExtension.class)
class GlobalExceptionHandlerTest {

    @Mock private ResponseHandler responseHandler;

    private final AtomicReference<String> lastMessage = new AtomicReference<>();

    private GlobalExceptionHandler handler() {
        when(responseHandler.error(anyString(), any(ApiStatus.class), any(HttpStatus.class)))
                .thenAnswer(inv -> {
                    lastMessage.set(inv.getArgument(0));
                    return ResponseEntity.status(inv.getArgument(2)).body(null);
                });
        return new GlobalExceptionHandler(responseHandler);
    }

    private static DataIntegrityViolationException integrity(String rootMessage) {
        return new DataIntegrityViolationException("could not execute statement",
                new SQLException(rootMessage));
    }

    @Test
    @DisplayName("Wrong HTTP method → 405 Method Not Allowed (was 500)")
    void wrongMethod_returns405() {
        ResponseEntity<ApiResponse<Void>> response =
                handler().handleMethodNotSupported(new HttpRequestMethodNotSupportedException("GET"));

        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, response.getStatusCode());
    }

    @Test
    @DisplayName("Unknown path → 404 Not Found (was 500)")
    void unknownPath_returns404() {
        ResponseEntity<ApiResponse<Void>> response =
                handler().handleNoResourceFound(new NoResourceFoundException(HttpMethod.GET, "/api/v1/nope", ""));

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
    }

    @Test
    @DisplayName("A NOT NULL violation names the missing field instead of claiming a duplicate")
    void notNullViolation_namesField() {
        ResponseEntity<ApiResponse<Void>> response = handler().handleDataIntegrity(integrity(
                "ERROR: null value in column \"logo_allowed\" of relation \"firms\" violates not-null constraint"));

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("Missing required value for field: logoAllowed", lastMessage.get());
    }

    @Test
    @DisplayName("A username unique violation still reports the duplicate it is")
    void usernameDuplicate_reportsUsername() {
        handler().handleDataIntegrity(integrity(
                "ERROR: duplicate key value violates unique constraint \"users_username_firm_id_key\" "
                        + "Detail: Key (username, firm_id)=(admin, null) already exists."));

        assertEquals("Username already exists", lastMessage.get());
    }

    @Test
    @DisplayName("An unrecognised constraint keeps the generic message")
    void unknownConstraint_staysGeneric() {
        handler().handleDataIntegrity(integrity(
                "ERROR: duplicate key value violates unique constraint \"some_other_key\""));

        assertEquals("A record with this data already exists", lastMessage.get());
    }
}
