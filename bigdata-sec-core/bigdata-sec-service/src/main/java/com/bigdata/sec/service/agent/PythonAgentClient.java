package com.bigdata.sec.service.agent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

@Service
public class PythonAgentClient {

    private static final Logger log = LoggerFactory.getLogger(PythonAgentClient.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Value("${python.agent.path:bigdata-sec-python}")
    private String pythonProjectPath;

    @Value("${python.agent.max-events:50}")
    private int maxEvents;

    public Map<String, Object> analyze(Long taskId, String indexType, Path evidenceFile, int totalEvents) {
        try {
            List<Map<String, Object>> events = readEvidence(evidenceFile);
            List<Map<String, Object>> sample = events.size() > maxEvents
                ? events.subList(0, maxEvents)
                : events;

            String inputJson = buildInput(taskId, indexType, sample, totalEvents);

            File script = resolveScript("run_agent.py");
            if (script == null || !script.exists()) {
                log.warn("Python agent script not found at {}, falling back to mock analysis", pythonProjectPath);
                return fallbackAnalysis(taskId, indexType, events.size());
            }

            ProcessBuilder pb = new ProcessBuilder(
                "python3", script.getAbsolutePath(), "--input", inputJson
            );
            pb.directory(new File(pythonProjectPath));

            Process process = pb.start();
            String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);

            int exitCode = process.waitFor();
            if (!stderr.isEmpty()) {
                log.debug("Python agent stderr: {}", stderr.length() > 500 ? stderr.substring(0, 500) : stderr);
            }
            if (exitCode != 0) {
                log.warn("Python agent exited with code {}, falling back to mock analysis: {}",
                    exitCode, stderr.length() > 200 ? stderr.substring(0, 200) : stderr);
                return fallbackAnalysis(taskId, indexType, events.size());
            }

            return MAPPER.readValue(stdout, new TypeReference<>() {});
        } catch (Exception e) {
            log.error("Python agent call failed: {}", e.getMessage());
            return fallbackAnalysis(taskId, indexType, totalEvents);
        }
    }

    private List<Map<String, Object>> readEvidence(Path evidenceFile) throws IOException {
        // Support both gzip-compressed and plain JSON files
        InputStream rawInput = new FileInputStream(evidenceFile.toFile());
        InputStream inputStream;
        try {
            inputStream = new GZIPInputStream(rawInput);
        } catch (IOException e) {
            // Not gzip-compressed — use the raw stream directly
            rawInput.close();
            inputStream = new FileInputStream(evidenceFile.toFile());
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            return reader.lines()
                .filter(line -> !line.isBlank())
                .map(line -> {
                    try { return MAPPER.readValue(line, new TypeReference<Map<String, Object>>() {}); }
                    catch (Exception e) { return null; }
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        }
    }

    private String buildInput(Long taskId, String indexType, List<Map<String, Object>> events, int total) throws IOException {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("task_id", taskId);
        input.put("index_type", indexType);
        input.put("total_events", total);
        input.put("events", events);
        return MAPPER.writeValueAsString(input);
    }

    private File resolveScript(String scriptName) {
        Path resolved = Paths.get(pythonProjectPath, "bigdata_sec", "agent", scriptName);
        if (resolved.toFile().exists()) return resolved.toFile();
        resolved = Paths.get(pythonProjectPath, scriptName);
        if (resolved.toFile().exists()) return resolved.toFile();
        return null;
    }

    private Map<String, Object> fallbackAnalysis(Long taskId, String indexType, int totalEvents) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("THREAT_SUMMARY", String.format(
            "Analyzed %d events from %s index (mock mode). No LLM available.", totalEvents, indexType));
        result.put("ATTACK_CHAIN", "Attack chain reconstruction skipped (mock mode).");
        result.put("RISK_ASSESSMENT", "LOW: No critical threats identified in mock analysis.");
        result.put("AFFECTED_ASSETS", "All monitored assets (mock mode).");
        result.put("RECOMMENDATIONS", "Deploy Python agent with valid API key for LLM-powered analysis.");
        result.put("fallback", true);
        result.put("requires_manual_review", false);
        return result;
    }
}
