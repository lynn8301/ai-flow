package com.aiflow.flow.service;

import com.aiflow.flow.exception.OrderBusinessException;
import com.aiflow.flow.enums.OrderErrorCodeEnum;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.time.Duration;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderDedupLockService {

    private static final String LOCK_VALUE = "1";

    private final StringRedisTemplate stringRedisTemplate;

    @Value("${order.dedup.ttl-seconds:5}")
    private long ttlSeconds = 5L;

    public boolean tryAcquireLock(String dedupKey) {
        Assert.isTrue(StringUtils.hasText(dedupKey), "Dedup key must not be blank");
        long effectiveTtl = ttlSeconds > 0 ? ttlSeconds : 5L;
        try {
            Boolean acquired = stringRedisTemplate.opsForValue()
                    .setIfAbsent(dedupKey, LOCK_VALUE, Duration.ofSeconds(effectiveTtl));
            return Boolean.TRUE.equals(acquired);
        } catch (Exception ex) {
            log.error("Failed to acquire Redis dedup lock for key={}", dedupKey, ex);
            throw new OrderBusinessException(
                    OrderErrorCodeEnum.DEDUP_SERVICE_UNAVAILABLE,
                    "Redis deduplication service unavailable",
                    ex
            );
        }
    }

    public void releaseLock(String dedupKey) {
        if (!StringUtils.hasText(dedupKey)) {
            return;
        }
        try {
            stringRedisTemplate.delete(dedupKey);
            log.info("Released Redis dedup lock for key={}", dedupKey);
        } catch (Exception ex) {
            log.error("Failed to release Redis dedup lock for key={}", dedupKey, ex);
        }
    }
}
