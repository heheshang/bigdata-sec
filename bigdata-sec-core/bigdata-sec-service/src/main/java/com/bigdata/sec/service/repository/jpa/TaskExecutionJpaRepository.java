package com.bigdata.sec.service.repository.jpa;

import com.bigdata.sec.service.entity.TaskExecutionEntity;
import com.bigdata.sec.service.task.TaskState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface TaskExecutionJpaRepository extends JpaRepository<TaskExecutionEntity, Long> {

    List<TaskExecutionEntity> findByTaskConfigIdOrderByIdDesc(Long taskConfigId);

    @Query("SELECT te FROM TaskExecutionEntity te WHERE te.taskConfigId = :taskConfigId ORDER BY te.id DESC")
    List<TaskExecutionEntity> findExecutionVOsByTaskConfigId(@Param("taskConfigId") Long taskConfigId);

    @Modifying
    @Query(value = "UPDATE task_execution SET status = ?1::task_status, status_changed_at = now(), " +
           "finished_at = CASE WHEN ?1::task_status IN ('SUCCESS','FAILED','CANCELLED') THEN now() ELSE finished_at END " +
           "WHERE id = ?2", nativeQuery = true)
    void updateStatus(String status, Long id);

    @Modifying
    @Query(value = "UPDATE task_execution SET status = ?1::task_status, error_message = ?2, finished_at = now() " +
           "WHERE id = ?3", nativeQuery = true)
    void updateStatusWithError(String status, String errorMessage, Long id);

    @Modifying
    @Query(value = "UPDATE task_execution SET status = ?1::task_status, error_message = ?2, finished_at = now() " +
           "WHERE task_config_id = ?3 AND status = ?4::task_status", nativeQuery = true)
    void updateStatusByConfigIdAndStatus(String toStatus, String errorMessage, Long configId, String fromStatus);

    @Modifying
    @Query("UPDATE TaskExecutionEntity SET indexType = :indexType WHERE id = :id")
    void updateIndexType(@Param("id") Long id, @Param("indexType") String indexType);

    @Modifying
    @Query("UPDATE TaskExecutionEntity SET pipelineId = :pipelineId WHERE id = :id")
    void updatePipelineId(@Param("id") Long id, @Param("pipelineId") String pipelineId);

    @Modifying
    @Query("UPDATE TaskExecutionEntity SET esDeltaCursor = :cursor WHERE id = :id")
    void updateDeltaCursor(@Param("id") Long id, @Param("cursor") Instant cursor);

    @Query("SELECT te.esDeltaCursor FROM TaskExecutionEntity te WHERE te.taskConfigId = :taskConfigId " +
           "AND te.esDeltaCursor IS NOT NULL ORDER BY te.id DESC")
    List<Instant> findLatestDeltaCursor(@Param("taskConfigId") Long taskConfigId);

    @Query(value = "SELECT es_delta_cursor FROM task_execution WHERE task_config_id = ?1 " +
           "AND status = 'SUCCESS' ORDER BY finished_at DESC LIMIT 1", nativeQuery = true)
    Optional<Instant> findLastSuccessDeltaCursor(Long taskConfigId);

    @Modifying
    @Query(value = "UPDATE task_execution SET status = 'FAILED'::task_status, " +
           "error_message = 'Timeout: execution exceeded max duration', finished_at = now() " +
           "WHERE status = 'RUNNING'::task_status AND started_at < ?1", nativeQuery = true)
    int failRunningExpired(Instant deadline);

    @Modifying
    @Query(value = "UPDATE task_execution SET status = 'FAILED'::task_status, " +
           "error_message = 'Timeout: AI agent exceeded max duration', finished_at = now() " +
           "WHERE status = 'AI_PENDING'::task_status AND status_changed_at < ?1", nativeQuery = true)
    int failAiPendingExpired(Instant deadline);
}
