package com.bigdata.sec.common.es.delta;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class DeltaMiningTracker {

    private static final Logger log = LoggerFactory.getLogger(DeltaMiningTracker.class);

    private final DeltaMiningRepository deltaMiningRepository;

    public DeltaMiningTracker(DeltaMiningRepository deltaMiningRepository) {
        this.deltaMiningRepository = deltaMiningRepository;
    }

    public Instant getLastRun(String index, Long taskConfigId) {
        Instant cursor = deltaMiningRepository.findLastSuccessDeltaCursor(index, taskConfigId);
        log.info("Delta cursor for taskConfigId={} index={}: {}", taskConfigId, index, cursor);
        return cursor;
    }

    public void recordRun(Long taskExecutionId, Instant cursor) {
        log.info("Recording delta cursor: executionId={} cursor={}", taskExecutionId, cursor);
        deltaMiningRepository.updateDeltaCursor(taskExecutionId, cursor);
    }
}
