package com.aiflow.flow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = {"com.aiflow.flow", "com.aiflow.adapter"})
public class FlowServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FlowServiceApplication.class, args);
    }
}
