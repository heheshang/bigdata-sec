package com.bigdata.sec.service.repository.jpa;

import com.bigdata.sec.service.entity.TaskIdempotencyEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface IdempotencyJpaRepository extends JpaRepository<TaskIdempotencyEntity, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT te FROM TaskIdempotencyEntity te WHERE te.idempotencyKey = :key")
    Optional<TaskIdempotencyEntity> findByIdWithLock(@Param("key") String key);
}
