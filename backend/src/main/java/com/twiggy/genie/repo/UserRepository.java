package com.twiggy.genie.repo;

import com.twiggy.genie.model.UserEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface UserRepository extends JpaRepository<UserEntity, Long> {
    Optional<UserEntity> findByToken(String token);
    Optional<UserEntity> findByEmail(String email);
}
