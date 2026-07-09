package com.bigdata.sec.api.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    @GetMapping("/{id}")
    public ResponseEntity<String> getReport(@PathVariable Long id) {
        return ResponseEntity.ok("{}");
    }

    @GetMapping
    public ResponseEntity<String> listReports(
            @RequestParam(required = false) Long taskId) {
        return ResponseEntity.ok("[]");
    }
}
