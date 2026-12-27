package com.twiggy.genie.repo;

import com.twiggy.genie.model.DishEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface DishRepository extends JpaRepository<DishEntity, String> {
    List<DishEntity> findByRestaurantId(String restaurantId);
}
