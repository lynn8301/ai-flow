package com.aiflow.flow.exception;

import com.aiflow.flow.dto.ErrorResponse;
import com.aiflow.flow.enums.OrderErrorCodeEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.core.JacksonException;

@Slf4j
@RestControllerAdvice
public class OrderExceptionHandler {

    @ExceptionHandler(OrderBusinessException.class)
    public ResponseEntity<ErrorResponse> handleOrderBusinessException(OrderBusinessException ex) {
        OrderErrorCodeEnum errorCode = ex.getErrorCode();
        log.error("Order business exception: code={}, message={}", errorCode.name(), ex.getMessage(), ex);
        return ResponseEntity.status(errorCode.getHttpStatus())
                .body(ErrorResponse.builder()
                        .code(errorCode.name())
                        .message(ex.getMessage())
                        .build());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, JacksonException.class})
    public ResponseEntity<ErrorResponse> handleUnreadableMessage(Exception ex) {
        log.error("Malformed order request payload", ex);
        return ResponseEntity.status(OrderErrorCodeEnum.INVALID_REQUEST.getHttpStatus())
                .body(ErrorResponse.builder()
                        .code(OrderErrorCodeEnum.INVALID_REQUEST.name())
                        .message("Invalid request payload or enum value")
                        .build());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpectedException(Exception ex) {
        log.error("Unexpected error in flow-service", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ErrorResponse.builder()
                        .code("INTERNAL_ERROR")
                        .message("Unexpected server error")
                        .build());
    }
}
