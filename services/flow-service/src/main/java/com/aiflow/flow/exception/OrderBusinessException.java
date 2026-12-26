package com.aiflow.flow.exception;

import com.aiflow.flow.enums.OrderErrorCodeEnum;
import lombok.Getter;
import org.springframework.util.StringUtils;

@Getter
public class OrderBusinessException extends RuntimeException {

    private final OrderErrorCodeEnum errorCode;

    public OrderBusinessException(OrderErrorCodeEnum errorCode) {
        super(errorCode.getDefaultMessage());
        this.errorCode = errorCode;
    }

    public OrderBusinessException(OrderErrorCodeEnum errorCode, String message) {
        super(StringUtils.hasText(message) ? message : errorCode.getDefaultMessage());
        this.errorCode = errorCode;
    }

    public OrderBusinessException(OrderErrorCodeEnum errorCode, String message, Throwable cause) {
        super(StringUtils.hasText(message) ? message : errorCode.getDefaultMessage(), cause);
        this.errorCode = errorCode;
    }
}
