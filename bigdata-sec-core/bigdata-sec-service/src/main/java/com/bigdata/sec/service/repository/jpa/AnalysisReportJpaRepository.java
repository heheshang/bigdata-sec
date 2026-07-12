package com.bigdata.sec.service.repository.jpa;

import com.bigdata.sec.service.entity.AnalysisReportEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AnalysisReportJpaRepository extends JpaRepository<AnalysisReportEntity, Long> {

    List<AnalysisReportEntity> findByTaskExecutionIdOrderByIdDesc(Long taskExecutionId);

    @Query("SELECT ar FROM AnalysisReportEntity ar JOIN TaskExecutionEntity te ON ar.taskExecutionId = te.id " +
           "WHERE te.taskConfigId = :taskId ORDER BY ar.id DESC")
    List<AnalysisReportEntity> findByTaskId(@Param("taskId") Long taskId);

    List<AnalysisReportEntity> findAllByOrderByIdDesc();

    @Query(value = "SELECT raw_result FROM analysis_report WHERE task_execution_id = ?1 ORDER BY id DESC LIMIT 1",
           nativeQuery = true)
    String findRawResultByExecutionId(Long executionId);
}
