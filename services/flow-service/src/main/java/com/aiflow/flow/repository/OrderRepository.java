package com.aiflow.flow.repository;

import com.aiflow.flow.entity.OrderEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface OrderRepository extends JpaRepository<OrderEntity, Long> {

    Optional<OrderEntity> findByOrderNo(String orderNo);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE orders " +
                    "SET status = :nextStatus, updated_at = CURRENT_TIMESTAMP " +
                    "WHERE order_no = :orderNo AND status = :expectedStatus",
            nativeQuery = true
    )
    int updateStatusIfMatch(
            @Param("orderNo") String orderNo,
            @Param("expectedStatus") String expectedStatus,
            @Param("nextStatus") String nextStatus
    );
}
