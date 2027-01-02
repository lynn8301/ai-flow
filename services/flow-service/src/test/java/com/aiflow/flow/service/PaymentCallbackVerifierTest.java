package com.aiflow.flow.service;

import com.aiflow.flow.enums.OrderErrorCodeEnum;
import com.aiflow.flow.exception.OrderBusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PaymentCallbackVerifierTest {

    private static final long FIXED_EPOCH_SEC = 1_766_990_000L;
    private static final String TEST_SECRET = "test-callback-secret";

    private PaymentCallbackVerifier verifier;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(Instant.ofEpochSecond(FIXED_EPOCH_SEC), ZoneOffset.UTC);
        verifier = new PaymentCallbackVerifier(TEST_SECRET, 300L, fixedClock);
    }

    @Test
    void shouldPassWhenSignatureAndTimestampValid() {
        String ts = String.valueOf(FIXED_EPOCH_SEC);
        String body = "{\"paymentStatus\":\"SUCCESS\"}";
        String sig = verifier.computeSignature(ts, "ORD-1001", body);

        assertDoesNotThrow(() -> verifier.verify("ORD-1001", ts, sig, body));
        assertDoesNotThrow(() -> verifier.verify("ORD-1001", ts, sig.toUpperCase(Locale.ROOT), body));
    }

    @Test
    void shouldRejectWhenSignatureInvalid() {
        String ts = String.valueOf(FIXED_EPOCH_SEC);
        String body = "{\"paymentStatus\":\"SUCCESS\"}";
        String validSig = verifier.computeSignature(ts, "ORD-1001", body);

        OrderBusinessException wrongSigEx = assertThrows(OrderBusinessException.class,
                () -> verifier.verify("ORD-1001", ts, "deadbeef", body));
        assertEquals(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE, wrongSigEx.getErrorCode());

        OrderBusinessException tamperedBodyEx = assertThrows(OrderBusinessException.class,
                () -> verifier.verify("ORD-1001", ts, validSig, "{\"paymentStatus\":\"FAILED\"}"));
        assertEquals(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE, tamperedBodyEx.getErrorCode());

        OrderBusinessException tamperedOrderEx = assertThrows(OrderBusinessException.class,
                () -> verifier.verify("ORD-9999", ts, validSig, body));
        assertEquals(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE, tamperedOrderEx.getErrorCode());
    }

    @Test
    void shouldRejectWhenHeadersMissingOrBlank() {
        String ts = String.valueOf(FIXED_EPOCH_SEC);
        String body = "{\"paymentStatus\":\"SUCCESS\"}";
        String validSig = verifier.computeSignature(ts, "ORD-1001", body);

        assertEquals(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                assertThrows(OrderBusinessException.class,
                        () -> verifier.verify("ORD-1001", null, validSig, body)).getErrorCode());
        assertEquals(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                assertThrows(OrderBusinessException.class,
                        () -> verifier.verify("ORD-1001", ts, "   ", body)).getErrorCode());
        assertEquals(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                assertThrows(OrderBusinessException.class,
                        () -> verifier.verify("ORD-1001", ts, validSig, "")).getErrorCode());
    }

    @Test
    void shouldRejectWhenTimestampExpiredOrTooFarInFuture() {
        String body = "{\"paymentStatus\":\"SUCCESS\"}";

        String expiredTs = String.valueOf(FIXED_EPOCH_SEC - 301L);
        String expiredSig = verifier.computeSignature(expiredTs, "ORD-1001", body);
        assertEquals(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                assertThrows(OrderBusinessException.class,
                        () -> verifier.verify("ORD-1001", expiredTs, expiredSig, body)).getErrorCode());

        String futureTs = String.valueOf(FIXED_EPOCH_SEC + 301L);
        String futureSig = verifier.computeSignature(futureTs, "ORD-1001", body);
        assertEquals(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                assertThrows(OrderBusinessException.class,
                        () -> verifier.verify("ORD-1001", futureTs, futureSig, body)).getErrorCode());

        assertEquals(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE,
                assertThrows(OrderBusinessException.class,
                        () -> verifier.verify("ORD-1001", "not-a-number", futureSig, body)).getErrorCode());
    }

    @Test
    void shouldRejectWhenSecretNotConfigured() {
        Clock fixedClock = Clock.fixed(Instant.ofEpochSecond(FIXED_EPOCH_SEC), ZoneOffset.UTC);
        PaymentCallbackVerifier blankSecretVerifier = new PaymentCallbackVerifier("   ", 300L, fixedClock);

        OrderBusinessException ex = assertThrows(OrderBusinessException.class,
                () -> blankSecretVerifier.verify("ORD-1001", String.valueOf(FIXED_EPOCH_SEC), "any", "{\"paymentStatus\":\"SUCCESS\"}"));
        assertEquals(OrderErrorCodeEnum.INVALID_CALLBACK_SIGNATURE, ex.getErrorCode());
    }

    @Test
    void shouldPassAtExactAllowedSkewBoundary() {
        String body = "{\"paymentStatus\":\"SUCCESS\"}";

        String lowerBoundTs = String.valueOf(FIXED_EPOCH_SEC - 300L);
        String lowerSig = verifier.computeSignature(lowerBoundTs, "ORD-1001", body);
        assertDoesNotThrow(() -> verifier.verify("ORD-1001", lowerBoundTs, lowerSig, body));

        String upperBoundTs = String.valueOf(FIXED_EPOCH_SEC + 300L);
        String upperSig = verifier.computeSignature(upperBoundTs, "ORD-1001", body);
        assertDoesNotThrow(() -> verifier.verify("ORD-1001", upperBoundTs, upperSig, body));
    }

    @Test
    void shouldFailFastAtStartupWhenSecretMissingInStgOrProd() {
        Clock fixedClock = Clock.fixed(Instant.ofEpochSecond(FIXED_EPOCH_SEC), ZoneOffset.UTC);

        MockEnvironment stgEnv = new MockEnvironment().withProperty("spring.profiles.active", "stg");
        stgEnv.setActiveProfiles("stg");
        assertThrows(IllegalStateException.class,
                () -> new PaymentCallbackVerifier("   ", 300L, fixedClock, stgEnv));

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThrows(IllegalStateException.class,
                () -> new PaymentCallbackVerifier("", 300L, fixedClock, prodEnv));
    }

    @Test
    void shouldAllowStartupWhenSecretConfiguredInProd() {
        Clock fixedClock = Clock.fixed(Instant.ofEpochSecond(FIXED_EPOCH_SEC), ZoneOffset.UTC);
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        PaymentCallbackVerifier prodVerifier = new PaymentCallbackVerifier(TEST_SECRET, 300L, fixedClock, prodEnv);
        String ts = String.valueOf(FIXED_EPOCH_SEC);
        String body = "{\"paymentStatus\":\"SUCCESS\"}";
        String sig = prodVerifier.computeSignature(ts, "ORD-1001", body);

        assertDoesNotThrow(() -> prodVerifier.verify("ORD-1001", ts, sig, body));
    }
}
