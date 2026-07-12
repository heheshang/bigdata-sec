package com.bigdata.sec.service.task;

import com.bigdata.sec.service.dto.CreateTaskRequest;
import com.bigdata.sec.service.dto.TaskExecutionVO;
import com.bigdata.sec.service.dto.TaskVO;
import com.bigdata.sec.service.entity.AnalysisFeedbackEntity;
import com.bigdata.sec.service.entity.AnalysisReportEntity;
import com.bigdata.sec.service.entity.TaskConfigEntity;
import com.bigdata.sec.service.entity.TaskExecutionEntity;
import com.bigdata.sec.service.repository.jpa.AnalysisFeedbackJpaRepository;
import com.bigdata.sec.service.repository.jpa.AnalysisReportJpaRepository;
import com.bigdata.sec.service.repository.jpa.TaskConfigJpaRepository;
import com.bigdata.sec.service.repository.jpa.TaskExecutionJpaRepository;
import com.bigdata.sec.service.task.repository.AnalysisReportRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 任务配置中心 Service，管理任务 CRUD、执行记录、分析报告与手工审核。
 *
 * <p>核心职责：
 * <ul>
 *   <li>创建/查询/列表任务配置（TaskConfig）</li>
 *   <li>查询任务执行记录与状态引擎（通过 5 个 JPA Repository）</li>
 *   <li>创建分析报告（AnalysisReport）及下钻报告追加（jsonb_set 原生 SQL）</li>
 *   <li>手工审核：approve（标记 SUCCESS）/ dismiss（记录反馈 + 标记 FAILED）</li>
 *   <li>高风险实体提取（从 raw_result JSON 中解析）</li>
 * </ul>
 */
@Service
public class TaskConfigService {

    private static final Logger log = LoggerFactory.getLogger(TaskConfigService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final TaskConfigJpaRepository taskConfigJpaRepository;
    private final TaskExecutionJpaRepository taskExecutionJpaRepository;
    private final AnalysisReportJpaRepository analysisReportJpaRepository;
    private final AnalysisFeedbackJpaRepository analysisFeedbackJpaRepository;
    private final AnalysisReportRepository analysisReportRepository;

    public TaskConfigService(TaskConfigJpaRepository taskConfigJpaRepository,
                             TaskExecutionJpaRepository taskExecutionJpaRepository,
                             AnalysisReportJpaRepository analysisReportJpaRepository,
                             AnalysisFeedbackJpaRepository analysisFeedbackJpaRepository,
                             AnalysisReportRepository analysisReportRepository) {
        this.taskConfigJpaRepository = taskConfigJpaRepository;
        this.taskExecutionJpaRepository = taskExecutionJpaRepository;
        this.analysisReportJpaRepository = analysisReportJpaRepository;
        this.analysisFeedbackJpaRepository = analysisFeedbackJpaRepository;
        this.analysisReportRepository = analysisReportRepository;
    }

    public Long createTask(CreateTaskRequest req, String createdBy) {
        TaskConfigEntity entity = new TaskConfigEntity();
        entity.setTaskName(req.getTaskName());
        entity.setTaskType(req.getTaskType());
        entity.setParams(req.getParams() != null ? req.getParams() : "{}");
        entity.setCronExpr(req.getCronExpr());
        entity.setEnabled(false);
        entity.setCreatedBy(createdBy);
        TaskConfigEntity saved = taskConfigJpaRepository.save(entity);
        return saved.getId();
    }

    public TaskVO getTaskById(Long id) {
        return taskConfigJpaRepository.findById(id)
            .map(this::toTaskVO)
            .orElse(null);
    }

    public Page<TaskVO> listTasks(int page, int size) {
        PageRequest pageRequest = PageRequest.of(page, size);
        Page<TaskConfigEntity> entityPage = taskConfigJpaRepository.findAll(pageRequest);
        List<TaskVO> items = entityPage.getContent().stream()
            .map(this::toTaskVO)
            .collect(Collectors.toList());
        return new PageImpl<>(items, pageRequest, entityPage.getTotalElements());
    }

    private TaskVO toTaskVO(TaskConfigEntity entity) {
        TaskVO vo = new TaskVO();
        vo.setId(entity.getId());
        vo.setTaskName(entity.getTaskName());
        vo.setTaskType(entity.getTaskType());
        vo.setParams(entity.getParams());
        vo.setEnabled(entity.getEnabled() != null && entity.getEnabled());
        vo.setCreatedBy(entity.getCreatedBy());
        vo.setCreatedAt(entity.getCreatedAt());
        vo.setUpdatedAt(entity.getUpdatedAt());
        vo.setStatus(resolveLatestStatus(entity.getId()));
        vo.setExecutions(taskExecutionJpaRepository.findExecutionVOsByTaskConfigId(entity.getId())
            .stream().map(this::toTaskExecutionVO).collect(Collectors.toList()));
        return vo;
    }

    private TaskExecutionVO toTaskExecutionVO(TaskExecutionEntity entity) {
        TaskExecutionVO vo = new TaskExecutionVO();
        vo.setId(entity.getId());
        vo.setStatus(entity.getStatus() != null ? entity.getStatus().name() : null);
        vo.setPipelineId(entity.getPipelineId());
        vo.setErrorMessage(entity.getErrorMessage());
        vo.setStartedAt(entity.getStartedAt());
        vo.setFinishedAt(entity.getFinishedAt());
        vo.setCreatedAt(entity.getCreatedAt());
        return vo;
    }

    private String resolveLatestStatus(Long taskConfigId) {
        List<TaskExecutionEntity> executions =
            taskExecutionJpaRepository.findByTaskConfigIdOrderByIdDesc(taskConfigId);
        return executions.isEmpty() ? "PENDING" : executions.get(0).getStatus().name();
    }

    public List<Map<String, Object>> getExecutionsByTaskConfigId(Long taskConfigId) {
        return taskExecutionJpaRepository.findByTaskConfigIdOrderByIdDesc(taskConfigId).stream()
            .map(e -> Map.<String, Object>of(
                "id", e.getId(),
                "status", e.getStatus().name(),
                "pipeline_id", e.getPipelineId(),
                "error_message", e.getErrorMessage(),
                "started_at", e.getStartedAt(),
                "finished_at", e.getFinishedAt(),
                "created_at", e.getCreatedAt()
            ))
            .collect(Collectors.toList());
    }

    public void createReport(Long taskExecutionId, String reportType, String title,
                             String summary, String threatLevel, String evidencePath, String rawResult) {
        AnalysisReportEntity entity = new AnalysisReportEntity();
        entity.setTaskExecutionId(taskExecutionId);
        entity.setReportType(reportType);
        entity.setTitle(title);
        entity.setSummary(summary);
        entity.setThreatLevel(threatLevel);
        entity.setEvidencePath(evidencePath);
        entity.setRawResult(rawResult);
        analysisReportJpaRepository.save(entity);
    }

    public Long createChildExecution(Long parentExecutionId, Long taskConfigId, int miningDepth) {
        TaskExecutionEntity entity = new TaskExecutionEntity();
        entity.setTaskConfigId(taskConfigId);
        entity.setStatus(TaskState.DRILL_DOWN);
        entity.setMiningDepth(miningDepth);
        entity.setStartedAt(java.time.Instant.now());
        TaskExecutionEntity saved = taskExecutionJpaRepository.save(entity);
        return saved.getId();
    }

    public void appendDrillDownReport(Long taskExecutionId, Map<String, Object> drillReport) {
        try {
            String drillJson = MAPPER.writeValueAsString(drillReport);
            analysisReportRepository.appendDrillDownReport(taskExecutionId, drillJson);
        } catch (Exception e) {
            throw new RuntimeException("Failed to append drill-down report for execution " + taskExecutionId, e);
        }
    }

    public Map<String, Object> getReportById(Long id) {
        return analysisReportJpaRepository.findById(id)
            .map(this::toReportMap)
            .orElse(null);
    }

    private Map<String, Object> toReportMap(AnalysisReportEntity entity) {
        return Map.of(
            "id", entity.getId(),
            "task_execution_id", entity.getTaskExecutionId(),
            "report_type", entity.getReportType(),
            "title", entity.getTitle(),
            "summary", entity.getSummary(),
            "threat_level", entity.getThreatLevel(),
            "evidence_path", entity.getEvidencePath(),
            "raw_result", entity.getRawResult(),
            "created_at", entity.getCreatedAt()
        );
    }

    public void updateExecutionStatus(Long executionId, String status) {
        taskExecutionJpaRepository.updateStatus(status, executionId);
    }

    public List<Map<String, Object>> listReports(Long taskId) {
        if (taskId != null) {
            return analysisReportJpaRepository.findByTaskId(taskId).stream()
                .map(this::toReportMap)
                .collect(Collectors.toList());
        }
        return analysisReportJpaRepository.findAllByOrderByIdDesc().stream()
            .map(this::toReportMap)
            .collect(Collectors.toList());
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> fetchHighRiskEntities(Long executionId) {
        String rawJson = analysisReportJpaRepository.findRawResultByExecutionId(executionId);
        if (rawJson == null) return List.of();

        try {
            Map<String, Object> raw = MAPPER.readValue(rawJson, Map.class);
            Object entities = raw.get("high_risk_entities");
            return entities instanceof List ? (List<Map<String, Object>>) entities : List.of();
        } catch (Exception e) {
            log.warn("Failed to parse raw_result for execution {}: {}", executionId, e.getMessage());
            return List.of();
        }
    }

    @Transactional
    public void reviewExecution(Long executionId, String action, String reason, String dismissedBy) {
        TaskExecutionEntity exec = taskExecutionJpaRepository.findById(executionId)
            .orElseThrow(() -> new IllegalStateException("Execution not found: " + executionId));
        TaskState status = exec.getStatus();
        if (status != TaskState.PENDING_MANUAL_REVIEW) {
            throw new IllegalStateException("Task not in PENDING_MANUAL_REVIEW state: " + status);
        }

        if ("approve".equals(action)) {
            taskExecutionJpaRepository.updateStatus("SUCCESS", executionId);
            log.info("Execution {} approved (action=approve)", executionId);
        } else if ("dismiss".equals(action)) {
            List<Map<String, Object>> entities = fetchHighRiskEntities(executionId);
            for (Map<String, Object> entity : entities) {
                AnalysisFeedbackEntity fb = new AnalysisFeedbackEntity();
                fb.setTaskExecutionId(executionId);
                fb.setEntityType(entity.get("type").toString());
                fb.setEntityValue(entity.get("value").toString());
                fb.setAction("dismiss");
                fb.setReason(reason);
                fb.setDismissedBy(dismissedBy != null ? dismissedBy : "analyst");
                analysisFeedbackJpaRepository.save(fb);
            }
            taskExecutionJpaRepository.updateStatus("FAILED", executionId);
            log.info("Execution {} dismissed with {} entities (action=dismiss)", executionId, entities.size());
        } else {
            throw new IllegalArgumentException("Invalid review action: " + action);
        }
    }
}
