package com.bigdata.sec.common.evidence;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * 证据打包压缩器：将事件列表压缩为 GZip JSON Lines 格式。
 *
 * <p>支持去重（委托 EvidenceFieldFilter）、字段裁剪和压缩比估算。
 * 输出路径格式：{outputDir}/evidence_{taskId}_{indexType}_{yyyyMMdd}.jsonl.gz
 */
public class EvidenceBundleCompressor {

    private static final Logger log = LoggerFactory.getLogger(EvidenceBundleCompressor.class);

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd");
    private final ObjectMapper mapper = new ObjectMapper();
    private final EvidenceFieldFilter filter;

    public EvidenceBundleCompressor(EvidenceFieldFilter filter) {
        this.filter = filter;
    }

    /**
     * 压缩事件列表为 JSON Lines 格式的 GZip 文件。
     *
     * <p>每条记录先经 EvidenceFieldFilter 去重 + 字段裁剪，再写入压缩流。
     */
    public String compressToJsonLines(List<Map<String, Object>> records, Path outputDir, String taskId, String indexType) throws IOException {
        Files.createDirectories(outputDir);

        String date = LocalDate.now().format(DATE_FMT);
        String filename = String.format("evidence_%s_%s_%s.jsonl.gz", taskId, indexType, date.replace("/", ""));
        Path outFile = outputDir.resolve(filename);

        int totalRecords = records.size();
        int writtenCount = 0;
        try (GZIPOutputStream gzip = new GZIPOutputStream(new FileOutputStream(outFile.toFile()));
             BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(gzip, StandardCharsets.UTF_8))) {
            for (Map<String, Object> record : records) {
                if (!filter.isDuplicate(record)) {
                    Map<String, Object> filtered = filter.filter(record);
                    writer.write(mapper.writeValueAsString(filtered));
                    writer.newLine();
                    writtenCount++;
                }
            }
        }
        log.info("Compressed: taskId={} indexType={} total={} written={} output={}",
            taskId, indexType, records.size(), writtenCount, outFile);
        return outFile.toString();
    }

    /** 估算过滤后的压缩比（用于日志和监控） */
    public long estimateCompressionRatio(List<Map<String, Object>> records) {
        if (records.isEmpty()) return 0;
        long rawSize = records.stream()
            .mapToLong(r -> r.toString().length())
            .sum();
        EvidenceFieldFilter estimateFilter = this.filter;
        long filteredSize = records.stream()
            .map(estimateFilter::filter)
            .mapToLong(r -> r.toString().length())
            .sum();
        long ratio = rawSize > 0 ? (rawSize / filteredSize) : 1;
        log.debug("Estimated compression ratio: {} (raw={} filtered={})", ratio, rawSize, filteredSize);
        return ratio;
    }
}