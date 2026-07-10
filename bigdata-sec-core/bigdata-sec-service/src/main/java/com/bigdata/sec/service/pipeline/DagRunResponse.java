package com.bigdata.sec.service.pipeline;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * DTO matching the Airflow REST API /dagRuns response.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class DagRunResponse {

    @JsonProperty("dag_run_id")
    private String dagRunId;

    @JsonProperty("dag_id")
    private String dagId;

    @JsonProperty("state")
    private String state;

    @JsonProperty("execution_date")
    private String executionDate;

    @JsonProperty("start_date")
    private String startDate;

    @JsonProperty("end_date")
    private String endDate;

    @JsonProperty("conf")
    private Object conf;

    public DagRunResponse() {}

    public String getDagRunId() { return dagRunId; }
    public void setDagRunId(String dagRunId) { this.dagRunId = dagRunId; }

    public String getDagId() { return dagId; }
    public void setDagId(String dagId) { this.dagId = dagId; }

    public String getState() { return state; }
    public void setState(String state) { this.state = state; }

    public String getExecutionDate() { return executionDate; }
    public void setExecutionDate(String executionDate) { this.executionDate = executionDate; }

    public String getStartDate() { return startDate; }
    public void setStartDate(String startDate) { this.startDate = startDate; }

    public String getEndDate() { return endDate; }
    public void setEndDate(String endDate) { this.endDate = endDate; }

    public Object getConf() { return conf; }
    public void setConf(Object conf) { this.conf = conf; }

    public DagRunState getDagRunState() {
        return DagRunState.fromString(state);
    }
}
