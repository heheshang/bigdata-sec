package com.bigdata.sec.api.controller;

import com.bigdata.sec.service.task.TaskConfigService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private final TaskConfigService taskConfigService;

    public ReportController(TaskConfigService taskConfigService) {
        this.taskConfigService = taskConfigService;
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> getReport(@PathVariable Long id) {
        Map<String, Object> report = taskConfigService.getReportById(id);
        if (report == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(report);
    }

    @GetMapping
    public ResponseEntity<java.util.List<Map<String, Object>>> listReports(
            @RequestParam(required = false) Long taskId) {
        return ResponseEntity.ok(taskConfigService.listReports(taskId));
    }
}