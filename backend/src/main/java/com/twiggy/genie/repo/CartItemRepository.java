package com.twiggy.genie.repo;

import com.twiggy.genie.model.CartItemEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Optional;

public interface CartItemRepository extends JpaRepository<CartItemEntity, Long> {
    List<CartItemEntity> findByUserId(Long userId);
    Optional<CartItemEntity> findByUserIdAndDishId(Long userId, String dishId);
    @Transactional void deleteByUserId(Long userId);
    @Transactional void deleteByUserIdAndDishId(Long userId, String dishId);
}
