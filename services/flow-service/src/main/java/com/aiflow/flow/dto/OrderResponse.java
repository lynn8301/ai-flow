package com.aiflow.flow.dto;

import com.aiflow.flow.enums.OrderStatusEnum;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class OrderResponse {

    private String orderNo;
    private String userId;
    private String productId;
    private Integer quantity;
    private OrderStatusEnum status;

    public static OrderResponse forPaymentCallback(String orderNo, OrderStatusEnum status) {
        return OrderResponse.builder()
                .orderNo(orderNo)
                .status(status)
                .build();
    }
}
