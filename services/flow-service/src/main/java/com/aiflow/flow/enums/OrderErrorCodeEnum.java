package com.aiflow.flow.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum OrderErrorCodeEnum {

    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Invalid order request"),
    PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "Product inventory not found"),
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "Order not found"),
    DUPLICATE_ORDER_REQUEST(HttpStatus.CONFLICT, "Duplicate order request detected"),
    INSUFFICIENT_STOCK(HttpStatus.CONFLICT, "Insufficient product stock"),
    INVALID_ORDER_STATUS(HttpStatus.CONFLICT, "Order status does not allow this transition"),
    INVALID_CALLBACK_SIGNATURE(HttpStatus.UNAUTHORIZED, "Invalid payment callback signature"),
    DEDUP_SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Order deduplication service unavailable");

    private final HttpStatus httpStatus;
    private final String defaultMessage;
}
