package com.aiflow.adapter.core;

import com.aiflow.adapter.enums.ExternalDomainEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.CollectionUtils;
import org.springframework.util.ObjectUtils;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 管理所有外部 Domain Component 的註冊中心。
 * Spring 啟動時自動收集所有 ExternalDomainComponent 實作並依 ExternalDomainEnum 對應。
 */
@Slf4j
@Component
public class DomainClientRegistry {

    private final Map<ExternalDomainEnum, ExternalDomainComponent> componentMap = new EnumMap<>(ExternalDomainEnum.class);

    public DomainClientRegistry(List<ExternalDomainComponent> components) {
        if (CollectionUtils.isEmpty(components)) {
            log.info("No ExternalDomainComponent beans registered.");
            return;
        }
        for (ExternalDomainComponent component : components) {
            Assert.notNull(component, "ExternalDomainComponent must not be null");
            ExternalDomainEnum domain = component.getDomain();
            Assert.notNull(domain, "ExternalDomainComponent domain must not be null");
            if (componentMap.containsKey(domain)) {
                log.error("Duplicate ExternalDomainComponent registered for domain: {}", domain);
                throw new IllegalStateException("Duplicate ExternalDomainComponent for domain: " + domain);
            }
            componentMap.put(domain, component);
            log.info("Registered ExternalDomainComponent for domain: {}", domain);
        }
    }

    public ExternalDomainComponent getComponent(ExternalDomainEnum domain) {
        Assert.notNull(domain, "ExternalDomainEnum must not be null");
        ExternalDomainComponent component = componentMap.get(domain);
        if (ObjectUtils.isEmpty(component)) {
            log.error("No ExternalDomainComponent found for domain: {}", domain);
            throw new IllegalArgumentException("Unregistered external domain: " + domain);
        }
        return component;
    }
}
