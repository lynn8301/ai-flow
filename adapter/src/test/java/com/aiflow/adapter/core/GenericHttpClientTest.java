package com.aiflow.adapter.core;

import com.aiflow.adapter.enums.ExternalDomainEnum;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GenericHttpClientTest {

    private StubHttpClient stubHttpClient;
    private GenericHttpClient genericHttpClient;

    @BeforeEach
    void setUp() {
        stubHttpClient = new StubHttpClient();
        ExternalDomainComponent component = new ExternalDomainComponent() {
            @Override
            public ExternalDomainEnum getDomain() {
                return ExternalDomainEnum.DEFAULT;
            }

            @Override
            public String getBaseUrl() {
                return "https://api.example.com/";
            }

            @Override
            public Map<String, String> getDefaultHeaders() {
                return Map.of("X-Api-Key", "secret-key");
            }

            @Override
            public Duration getTimeout() {
                return Duration.ofSeconds(5);
            }
        };
        DomainClientRegistry registry = new DomainClientRegistry(List.of(component));
        genericHttpClient = new GenericHttpClient(registry, new ObjectMapper(), stubHttpClient);
    }

    @Test
    void shouldSendGetWithDomainConfigAndDeserializeResponse() {
        stubHttpClient.setNextResponse(200, "{\"status\":\"OK\"}");

        SampleResponse result = genericHttpClient.sendGet(
                ExternalDomainEnum.DEFAULT,
                "v1/health",
                Map.of("X-Trace-Id", "trace-123"),
                SampleResponse.class
        );

        assertEquals("OK", result.status());
        HttpRequest sentRequest = stubHttpClient.getLastRequest();
        assertEquals("GET", sentRequest.method());
        assertEquals("https://api.example.com/v1/health", sentRequest.uri().toString());
        assertEquals("secret-key", sentRequest.headers().firstValue("X-Api-Key").orElse(""));
        assertEquals("trace-123", sentRequest.headers().firstValue("X-Trace-Id").orElse(""));
    }

    @Test
    void shouldThrowWhenExternalApiReturnsErrorStatus() {
        stubHttpClient.setNextResponse(500, "Internal Server Error");

        assertThrows(IllegalStateException.class, () ->
                genericHttpClient.sendPost(ExternalDomainEnum.DEFAULT, "/v1/jobs", Map.of("name", "test"), null, String.class)
        );
    }

    @Test
    void shouldThrowWhenPathIsBlank() {
        assertThrows(IllegalArgumentException.class, () ->
                genericHttpClient.sendGet(ExternalDomainEnum.DEFAULT, "   ", null, String.class)
        );
    }

    public record SampleResponse(String status) {
    }

    private static class StubHttpClient extends HttpClient {

        private int statusCode = 200;
        private String responseBody = "";
        private HttpRequest lastRequest;

        void setNextResponse(int statusCode, String responseBody) {
            this.statusCode = statusCode;
            this.responseBody = responseBody;
        }

        HttpRequest getLastRequest() {
            return lastRequest;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler) {
            this.lastRequest = request;
            return (HttpResponse<T>) new StubHttpResponse(request, statusCode, responseBody);
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler, HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<CookieHandler> cookieHandler() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> connectTimeout() {
            return Optional.empty();
        }

        @Override
        public Redirect followRedirects() {
            return Redirect.NEVER;
        }

        @Override
        public Optional<ProxySelector> proxy() {
            return Optional.empty();
        }

        @Override
        public SSLContext sslContext() {
            return null;
        }

        @Override
        public SSLParameters sslParameters() {
            return new SSLParameters();
        }

        @Override
        public Optional<Authenticator> authenticator() {
            return Optional.empty();
        }

        @Override
        public Version version() {
            return Version.HTTP_1_1;
        }

        @Override
        public Optional<Executor> executor() {
            return Optional.empty();
        }
    }

    private record StubHttpResponse(HttpRequest request, int statusCode, String body) implements HttpResponse<String> {

        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(Map.of(), (a, b) -> true);
        }

        @Override
        public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public URI uri() {
            return request.uri();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }
    }
}
