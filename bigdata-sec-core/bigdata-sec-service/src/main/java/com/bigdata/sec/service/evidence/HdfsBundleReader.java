package com.bigdata.sec.service.evidence;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

/**
 * Reads agent-bundle JSON files from HDFS (or local filesystem in dev mode).
 *
 * <p>In dev mode, reads from {@code file:///tmp/hdfs_data/bundles/{taskId}/}.
 * The reader walks all subdirectories (one per index), reads every {@code .json} file,
 * and deserializes them into {@link AgentBundle} instances.
 */
@Component
public class HdfsBundleReader {

    private static final Logger log = LoggerFactory.getLogger(HdfsBundleReader.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Value("${hdfs.bundles.base-path:/tmp/hdfs_data/bundles}")
    private String bundlesBasePath;

    /**
     * Read all agent bundles for the given task ID.
     *
     * <p>Scans the directory {@code {bundlesBasePath}/{taskId}/} recursively for
     * {@code .json} files. Each file is expected to contain a single JSON object
     * conforming to the {@link AgentBundle} schema, or a JSON array of bundles.
     *
     * @param taskId the task identifier (used as subdirectory name)
     * @return list of deserialized AgentBundle objects (may be empty)
     */
    public List<AgentBundle> readBundles(String taskId) {
        Path baseDir = Paths.get(bundlesBasePath, taskId);

        if (!Files.exists(baseDir) || !Files.isDirectory(baseDir)) {
            log.warn("Bundle directory does not exist: {}", baseDir);
            return Collections.emptyList();
        }

        List<AgentBundle> bundles = new ArrayList<>();

        try {
            Files.walkFileTree(baseDir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (file.toString().endsWith(".json")) {
                        try {
                            bundles.addAll(readBundleFile(file));
                        } catch (Exception e) {
                            log.warn("Failed to read bundle file {}: {}", file, e.getMessage());
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    log.warn("Failed to access file {}: {}", file, exc.getMessage());
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            log.error("Failed to walk bundle directory {}: {}", baseDir, e.getMessage());
        }

        log.info("Read {} bundles from {}", bundles.size(), baseDir);
        return bundles;
    }

    /**
     * Read a single JSON file and return the bundles it contains.
     * Supports both a single AgentBundle object and a JSON array of bundles.
     */
    private List<AgentBundle> readBundleFile(Path file) throws IOException {
        String content = Files.readString(file, StandardCharsets.UTF_8).trim();
        if (content.isBlank()) {
            log.debug("Empty bundle file: {}", file);
            return Collections.emptyList();
        }

        if (content.startsWith("[")) {
            List<AgentBundle> bundles = MAPPER.readValue(content, new TypeReference<List<AgentBundle>>() {});
            log.debug("Read {} bundles from array file: {}", bundles.size(), file);
            return bundles;
        }

        AgentBundle bundle = MAPPER.readValue(content, AgentBundle.class);
        if (bundle != null) {
            log.debug("Read single bundle from file: {}", file);
            return List.of(bundle);
        }
        log.debug("Empty bundle content in file: {}", file);
        return Collections.emptyList();
    }
}
