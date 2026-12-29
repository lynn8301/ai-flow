package com.aiflow.flow.repository;

import com.aiflow.flow.entity.InventoryEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InventoryRepository extends JpaRepository<InventoryEntity, Long> {

    boolean existsByProductId(String productId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE inventory " +
                    "SET available_stock = available_stock - :quantity, updated_at = CURRENT_TIMESTAMP " +
                    "WHERE product_id = :productId AND available_stock >= :quantity",
            nativeQuery = true
    )
    int deductStock(@Param("productId") String productId, @Param("quantity") int quantity);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE inventory " +
                    "SET available_stock = available_stock + :quantity, updated_at = CURRENT_TIMESTAMP " +
                    "WHERE product_id = :productId",
            nativeQuery = true
    )
    int restoreStock(@Param("productId") String productId, @Param("quantity") int quantity);
}
