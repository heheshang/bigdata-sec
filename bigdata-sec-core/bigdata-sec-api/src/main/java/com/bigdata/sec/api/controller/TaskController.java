package com.bigdata.sec.api.controller;

import com.bigdata.sec.api.dto.CreateTaskRequest;
import com.bigdata.sec.api.dto.TaskVO;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Optional;

@RestController
@RequestMapping("/api/v1/tasks")
public class TaskController {

    private final com.bigdata.sec.service.task.TaskOrchestrator orchestrator;

    public TaskController(com.bigdata.sec.service.task.TaskOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @PostMapping
    public ResponseEntity<Long> createTask(
            @RequestBody CreateTaskRequest req,
            @RequestHeader("Idempotency-Key") Optional<String> idempotencyKey) {
        return ResponseEntity.ok(1L);
    }

    @PostMapping("/{id}/start")
    public ResponseEntity<Void> startTask(@PathVariable Long id) {
        orchestrator.executeTask(id);
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<Void> cancelTask(@PathVariable Long id) {
        return ResponseEntity.ok().build();
    }

    @GetMapping("/{id}")
    public ResponseEntity<TaskVO> getTask(@PathVariable Long id) {
        return ResponseEntity.ok(new TaskVO(id, "stub", "SPARK_MINING", "PENDING", null));
    }

    @GetMapping
    public ResponseEntity<Page<TaskVO>> listTasks(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(Page.empty());
    }
}
