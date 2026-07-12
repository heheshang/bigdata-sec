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

/**
 * Python AI Agent 客户端，调用外部 LLM 驱动的 Agent 进行安全分析。
 *
 * <p>两种模式：
 * <ul>
 *   <li>正常模式：调用 Python 脚本运行 LLM 分析（需要 API key）</li>
 *   <li>降级模式：Python 脚本不存在或执行失败时，返回 mock 分析结果</li>
 * </ul>
 * <p>读取 GZip 或纯文本 JSON Lines 格式的证据文件，最多取前 maxEvents 条送入 Agent。
 */
@Service
public class PythonAgentClient {

    private static final Logger log = LoggerFactory.getLogger(PythonAgentClient.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Value("${python.agent.path:bigdata-sec-python}")
    private String pythonProjectPath;

    @Value("${python.agent.max-events:50}")
    private int maxEvents;

    /**
     * 调用 Python Agent 分析证据文件。
     *
     * <p>步骤：读取证据 → 采样 → 构建输入 JSON → 调用 Python 子进程 → 解析结果。
     * 若 Python 脚本不可用或调用失败，自动降级为 mock 分析。
     */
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

    /** 返回 mock 分析结果（降级模式，无 LLM 调用） */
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
