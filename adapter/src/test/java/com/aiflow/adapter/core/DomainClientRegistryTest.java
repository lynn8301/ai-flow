package com.aiflow.adapter.core;

import com.aiflow.adapter.enums.ExternalDomainEnum;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DomainClientRegistryTest {

    @Test
    void shouldReturnRegisteredComponentByDomain() {
        ExternalDomainComponent component = new TestDomainComponent(ExternalDomainEnum.DEFAULT, "https://api.example.com");
        DomainClientRegistry registry = new DomainClientRegistry(List.of(component));

        ExternalDomainComponent resolved = registry.getComponent(ExternalDomainEnum.DEFAULT);
        assertEquals("https://api.example.com", resolved.getBaseUrl());
    }

    @Test
    void shouldThrowWhenDuplicateDomainRegistered() {
        ExternalDomainComponent first = new TestDomainComponent(ExternalDomainEnum.DEFAULT, "https://first.example.com");
        ExternalDomainComponent second = new TestDomainComponent(ExternalDomainEnum.DEFAULT, "https://second.example.com");

        assertThrows(IllegalStateException.class, () -> new DomainClientRegistry(List.of(first, second)));
    }

    @Test
    void shouldThrowWhenDomainNotRegistered() {
        DomainClientRegistry registry = new DomainClientRegistry(Collections.emptyList());

        assertThrows(IllegalArgumentException.class, () -> registry.getComponent(ExternalDomainEnum.DEFAULT));
    }

    private record TestDomainComponent(ExternalDomainEnum domain, String baseUrl) implements ExternalDomainComponent {

        @Override
        public ExternalDomainEnum getDomain() {
            return domain;
        }

        @Override
        public String getBaseUrl() {
            return baseUrl;
        }
    }
}
