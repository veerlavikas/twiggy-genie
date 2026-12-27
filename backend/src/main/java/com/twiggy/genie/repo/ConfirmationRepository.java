package com.twiggy.genie.repo;

import com.twiggy.genie.model.ConfirmationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface ConfirmationRepository extends JpaRepository<ConfirmationEntity, String> {
    Optional<ConfirmationEntity> findByIdAndUserId(String id, Long userId);
}
