package com.aiflow.adapter.core;

import com.aiflow.adapter.enums.ExternalDomainEnum;

import java.time.Duration;
import java.util.Collections;
import java.util.Map;

/**
 * 各外部 Domain 設定元件介面。
 * 實作類別應標記為 Spring @Component，並直接從 deploy 環境設定注入對應參數（不另建 Properties 類）。
 */
public interface ExternalDomainComponent {

    ExternalDomainEnum getDomain();

    String getBaseUrl();

    default Map<String, String> getDefaultHeaders() {
        return Collections.emptyMap();
    }

    default Duration getTimeout() {
        return Duration.ofSeconds(10);
    }
}
