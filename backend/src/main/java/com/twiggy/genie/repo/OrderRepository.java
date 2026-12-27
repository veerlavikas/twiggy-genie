package com.twiggy.genie.repo;

import com.twiggy.genie.model.OrderEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<OrderEntity, String> {
    List<OrderEntity> findTop20ByUserIdOrderByCreatedAtEpochSecDesc(Long userId);
    Optional<OrderEntity> findByIdAndUserId(String id, Long userId);
}
