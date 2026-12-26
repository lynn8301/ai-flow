package com.aiflow.flow.controller;

import com.aiflow.flow.dto.CreateOrderRequest;
import com.aiflow.flow.dto.OrderResponse;
import com.aiflow.flow.dto.PaymentCallbackRequest;
import com.aiflow.flow.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(@RequestBody CreateOrderRequest request) {
        OrderResponse response = orderService.createOrder(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/{orderNo}/payment-callback")
    public ResponseEntity<OrderResponse> handlePaymentCallback(
            @PathVariable("orderNo") String orderNo,
            @RequestBody PaymentCallbackRequest request) {
        OrderResponse response = orderService.handlePaymentCallback(orderNo, request);
        return ResponseEntity.ok(response);
    }
}
