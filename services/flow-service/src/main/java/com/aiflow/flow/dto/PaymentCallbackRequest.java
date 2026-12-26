package com.aiflow.flow.dto;

import com.aiflow.flow.enums.PaymentCallbackStatusEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentCallbackRequest {

    private PaymentCallbackStatusEnum paymentStatus;
}
