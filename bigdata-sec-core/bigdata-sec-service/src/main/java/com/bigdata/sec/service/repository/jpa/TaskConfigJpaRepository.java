package com.bigdata.sec.service.repository.jpa;

import com.bigdata.sec.service.entity.TaskConfigEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TaskConfigJpaRepository extends JpaRepository<TaskConfigEntity, Long> {

    @Query(value = """
        SELECT tc.id, tc.task_name, tc.task_type, tc.params, tc.enabled,
        tc.created_by, tc.created_at, tc.updated_at,
        COALESCE(te.status, 'PENDING') AS status
        FROM task_config tc
        LEFT JOIN LATERAL (SELECT status FROM task_execution WHERE task_config_id = tc.id ORDER BY id DESC LIMIT 1) te ON true
        WHERE tc.id = :id
        """, nativeQuery = true)
    List<Object[]> findByIdWithStatus(@Param("id") Long id);

    @Query(value = """
        SELECT tc.id, tc.task_name, tc.task_type, tc.created_at,
        COALESCE(te.status, 'PENDING') AS status
        FROM task_config tc
        LEFT JOIN LATERAL (SELECT status FROM task_execution WHERE task_config_id = tc.id ORDER BY id DESC LIMIT 1) te ON true
        ORDER BY tc.id DESC
        """, countQuery = "SELECT COUNT(*) FROM task_config", nativeQuery = true)
    List<Object[]> findAllWithStatus();
}
