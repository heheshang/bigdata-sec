package com.bigdata.sec.service.pipeline;

/**
 * Airflow DAG run states mapped from the Airflow REST API.
 */
public enum DagRunState {
    QUEUED,
    RUNNING,
    SUCCESS,
    FAILED;

    public static DagRunState fromString(String value) {
        if (value == null) return FAILED;
        return switch (value.toUpperCase()) {
            case "QUEUED" -> QUEUED;
            case "RUNNING" -> RUNNING;
            case "SUCCESS" -> SUCCESS;
            default -> FAILED;
        };
    }
}
