package com.aiflow.adapter.core;

import com.aiflow.adapter.enums.ExternalDomainEnum;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.CollectionUtils;
import org.springframework.util.ObjectUtils;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * 通用外部 API 呼叫工具。
 * 統一使用 JDK 內建 java.net.http.HttpClient，並依不同 Domain 讀取對應的 ExternalDomainComponent 設定。
 */
@Slf4j
@Component
public class GenericHttpClient {

    private final DomainClientRegistry domainClientRegistry;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public GenericHttpClient(DomainClientRegistry domainClientRegistry, ObjectMapper objectMapper) {
        this(domainClientRegistry, objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build());
    }

    GenericHttpClient(DomainClientRegistry domainClientRegistry, ObjectMapper objectMapper, HttpClient httpClient) {
        Assert.notNull(domainClientRegistry, "DomainClientRegistry must not be null");
        Assert.notNull(objectMapper, "ObjectMapper must not be null");
        Assert.notNull(httpClient, "HttpClient must not be null");
        this.domainClientRegistry = domainClientRegistry;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    public <T> T sendGet(ExternalDomainEnum domain, String path, Map<String, String> extraHeaders, Class<T> responseType) {
        Assert.notNull(responseType, "Response type must not be null");
        ExternalDomainComponent component = domainClientRegistry.getComponent(domain);
        URI uri = buildUri(component.getBaseUrl(), path);

        HttpRequest request = buildRequestBuilder(uri, component, extraHeaders)
                .GET()
                .build();

        return executeRequest(domain, request, responseType);
    }

    public <T> T sendPost(ExternalDomainEnum domain, String path, Object requestBody, Map<String, String> extraHeaders, Class<T> responseType) {
        Assert.notNull(responseType, "Response type must not be null");
        ExternalDomainComponent component = domainClientRegistry.getComponent(domain);
        URI uri = buildUri(component.getBaseUrl(), path);

        try {
            String payload = ObjectUtils.isEmpty(requestBody) ? "" : objectMapper.writeValueAsString(requestBody);
            HttpRequest.Builder builder = buildRequestBuilder(uri, component, extraHeaders)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload));
            return executeRequest(domain, builder.build(), responseType);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Failed to serialize POST request body for domain={}, uri={}", domain, uri, ex);
            throw new IllegalStateException("Failed to serialize request body for domain: " + domain, ex);
        }
    }

    private URI buildUri(String baseUrl, String path) {
        Assert.isTrue(StringUtils.hasText(baseUrl), "Base URL must not be blank");
        Assert.isTrue(StringUtils.hasText(path), "Request path must not be blank");

        String normalizedBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String normalizedPath = path.startsWith("/") ? path : "/" + path;
        return URI.create(normalizedBase + normalizedPath);
    }

    private HttpRequest.Builder buildRequestBuilder(URI uri, ExternalDomainComponent component, Map<String, String> extraHeaders) {
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(uri);

        Duration timeout = component.getTimeout();
        if (!ObjectUtils.isEmpty(timeout)) {
            builder.timeout(timeout);
        }

        Map<String, String> defaultHeaders = component.getDefaultHeaders();
        if (!CollectionUtils.isEmpty(defaultHeaders)) {
            defaultHeaders.forEach(builder::header);
        }

        if (!CollectionUtils.isEmpty(extraHeaders)) {
            extraHeaders.forEach(builder::header);
        }

        return builder;
    }

    private <T> T executeRequest(ExternalDomainEnum domain, HttpRequest request, Class<T> responseType) {
        log.info("Sending external HTTP {} request to domain={}, uri={}", request.method(), domain, request.uri());
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int statusCode = response.statusCode();
            log.info("Received external HTTP response from domain={}, status={}", domain, statusCode);

            if (statusCode < 200 || statusCode >= 300) {
                log.error("External HTTP call failed for domain={}, uri={}, status={}, body={}",
                        domain, request.uri(), statusCode, response.body());
                throw new IllegalStateException("External API returned non-2xx status: " + statusCode);
            }

            if (responseType == String.class) {
                return responseType.cast(response.body());
            }
            if (!StringUtils.hasText(response.body())) {
                return null;
            }
            return objectMapper.readValue(response.body(), responseType);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.error("External HTTP call interrupted for domain={}, uri={}", domain, request.uri(), ex);
            throw new IllegalStateException("External HTTP call interrupted for domain: " + domain, ex);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("External HTTP call error for domain={}, uri={}", domain, request.uri(), ex);
            throw new IllegalStateException("External HTTP call failed for domain: " + domain, ex);
        }
    }
}
