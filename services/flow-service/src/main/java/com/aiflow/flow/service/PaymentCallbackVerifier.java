package com.aiflow.flow.service;

import com.aiflow.flow.enums.OrderErrorCodeEnum;
import com.aiflow.flow.exception.OrderBusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Locale;

@Slf4j
@Service
public class PaymentCallbackVerifier {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final long DEFAULT_ALLOWED_SKEW_SECONDS = 300L;

    private final String secret;
    private final long allowedSkewSeconds;
    private final Clock clock;

    @Autowired
    public PaymentCallbackVerifier(
            @Value("${payment.callback.secret:}") String secret,
            @Value("${payment.callback.allowed-skew-seconds:300}") long allowedSkewSeconds,
            Environment environment) {
        this(secret, allowedSkewSeconds, Clock.systemUTC(), environment);
    }

    PaymentCallbackVerifier(String secret, long allowedSkewSeconds, Clock clock) {
        this(secret, allowedSkewSeconds, clock, null);
    }

    PaymentCallbackVerifier(String secret, long allowedSkewSeconds, Clock clock, Environment environment) {
        this.secret = secret;
        this.allowedSkewSeconds = allowedSkewSeconds > 0 ? allowedSkewSeconds : DEFAULT_ALLOWED_SKEW_SECONDS;
        this.clock = clock != null ? clock : Clock.systemUTC();
        if (environment != null && environment.acceptsProfiles(Profiles.of("stg", "prod")) && !StringUtils.hasText(secret)) {
            log.error("PAYMENT_CALLBACK_SECRET must be configured when running with stg or prod profile");
            throw new IllegalStateException("PAYMENT_CALLBACK_SECRET must be configured in stg/prod profile");
        }
    }

    public void verify(String orderNo, String timestampHeader, String signatureHeader, String rawBody) {
        if (!StringUtils.hasText(secret)) {
            log.error("Payment callback secret is not configured; rejecting callback for orderNo={}", orderNo);
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                    "Payment callback signature verification is not configured");
        }
        if (!StringUtils.hasText(orderNo)
                || !StringUtils.hasText(timestampHeader)
                || !StringUtils.hasText(signatureHeader)
                || !StringUtils.hasText(rawBody)) {
            log.error("Missing required payment callback signature headers or body for orderNo={}", orderNo);
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                    "Missing required callback signature headers or payload");
        }

        String normalizedTimestamp = timestampHeader.trim();
        long timestampSec = parseTimestamp(orderNo, normalizedTimestamp);
        long nowSec = clock.instant().getEpochSecond();
        if (Math.abs(nowSec - timestampSec) > allowedSkewSeconds) {
            log.error("Payment callback timestamp outside allowed skew for orderNo={}, timestamp={}", orderNo, normalizedTimestamp);
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                    "Payment callback timestamp expired or invalid");
        }

        String expectedHex = computeSignature(normalizedTimestamp, orderNo.trim(), rawBody);
        String actualHex = signatureHeader.trim().toLowerCase(Locale.ROOT);
        if (!MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.UTF_8),
                actualHex.getBytes(StandardCharsets.UTF_8))) {
            log.error("Payment callback HMAC signature mismatch for orderNo={}", orderNo);
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                    "Invalid payment callback signature");
        }
    }

    public String computeSignature(String timestamp, String orderNo, String rawBody) {
        String payload = timestamp + "." + orderNo + "." + rawBody;
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            log.error("Failed to compute HMAC-SHA256 signature for orderNo={}", orderNo, ex);
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                    "Failed to verify callback signature", ex);
        }
    }

    private long parseTimestamp(String orderNo, String timestampHeader) {
        try {
            return Long.parseLong(timestampHeader);
        } catch (NumberFormatException ex) {
            log.error("Non-numeric payment callback timestamp for orderNo={}, timestamp={}", orderNo, timestampHeader);
            throw new OrderBusinessException(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                    "Invalid payment callback timestamp", ex);
        }
    }
}
