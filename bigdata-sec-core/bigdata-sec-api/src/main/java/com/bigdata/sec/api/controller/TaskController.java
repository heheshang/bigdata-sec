package com.bigdata.sec.api.controller;

import com.bigdata.sec.service.dto.CreateTaskRequest;
import com.bigdata.sec.service.dto.TaskVO;
import com.bigdata.sec.service.task.TaskConfigService;
import com.bigdata.sec.service.task.TaskOrchestrator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/tasks")
public class TaskController {

    private final TaskOrchestrator orchestrator;
    private final TaskConfigService taskConfigService;
    private final JdbcTemplate jdbc;

    public TaskController(TaskOrchestrator orchestrator, TaskConfigService taskConfigService, JdbcTemplate jdbc) {
        this.orchestrator = orchestrator;
        this.taskConfigService = taskConfigService;
        this.jdbc = jdbc;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> createTask(
            @Valid @RequestBody CreateTaskRequest req,
            @RequestHeader("Idempotency-Key") Optional<String> idempotencyKey) {
        String createdBy = "system";
        Long id = taskConfigService.createTask(req, createdBy);

        idempotencyKey.ifPresent(key ->
            jdbc.update("UPDATE task_idempotency SET task_config_id = ? WHERE idempotency_key = ? AND task_config_id = -1",
                id, key));

        return ResponseEntity.ok(Map.of("id", id));
    }

    @PostMapping("/{id}/start")
    public ResponseEntity<Void> startTask(@PathVariable Long id) {
        orchestrator.executeTask(id);
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/{id}/review")
    public ResponseEntity<Void> reviewTask(
            @PathVariable Long id,
            @RequestParam String action,
            @RequestParam(required = false) String reason,
            @RequestParam(required = false, defaultValue = "analyst") String dismissedBy) {
        if (!"approve".equals(action) && !"dismiss".equals(action)) {
            return ResponseEntity.badRequest().build();
        }
        List<Map<String, Object>> executions = taskConfigService.getExecutionsByTaskConfigId(id);
        if (executions.isEmpty()) return ResponseEntity.notFound().build();
        Map<String, Object> latestExec = executions.get(0);
        Long executionId = ((Number) latestExec.get("id")).longValue();
        String status = (String) latestExec.get("status");
        if (!"PENDING_MANUAL_REVIEW".equals(status)) {
            return ResponseEntity.badRequest().build();
        }
        taskConfigService.reviewExecution(executionId, action, reason, dismissedBy);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<Void> cancelTask(@PathVariable Long id) {
        List<Map<String, Object>> executions = taskConfigService.getExecutionsByTaskConfigId(id);
        for (Map<String, Object> exec : executions) {
            String status = (String) exec.get("status");
            if ("RUNNING".equals(status) || "QUEUED".equals(status)) {
                Long execId = ((Number) exec.get("id")).longValue();
                String pipelineId = (String) exec.get("pipeline_id");
                orchestrator.cancelTask(execId, pipelineId);
            }
        }
        return ResponseEntity.ok().build();
    }

    @GetMapping("/{id}")
    public ResponseEntity<TaskVO> getTask(@PathVariable Long id) {
        TaskVO task = taskConfigService.getTaskById(id);
        if (task == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(task);
    }

    @GetMapping
    public ResponseEntity<Page<TaskVO>> listTasks(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) int size) {
        return ResponseEntity.ok(taskConfigService.listTasks(page, size));
    }
}
