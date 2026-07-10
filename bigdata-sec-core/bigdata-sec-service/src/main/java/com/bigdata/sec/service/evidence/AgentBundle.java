package com.bigdata.sec.service.evidence;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Objects;

/**
 * Agent-bundle DTO matching the bundle schema defined in Incr1 design.
 *
 * <p>Each bundle groups related security events by a single entity (IP, hostname, or user),
 * with a time-ordered timeline and summary statistics for AI consumption.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class AgentBundle {

    @JsonProperty("bundle_id")
    private String bundleId;

    @JsonProperty("task_id")
    private String taskId;

    @JsonProperty("source_index")
    private String sourceIndex;

    private Entity entity;

    @JsonProperty("time_start")
    private String timeStart;

    @JsonProperty("time_end")
    private String timeEnd;

    private String summary;

    private Statistics statistics;

    private List<TimelineEvent> timeline;

    public AgentBundle() {}

    public String getBundleId() { return bundleId; }
    public void setBundleId(String bundleId) { this.bundleId = bundleId; }

    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }

    public String getSourceIndex() { return sourceIndex; }
    public void setSourceIndex(String sourceIndex) { this.sourceIndex = sourceIndex; }

    public Entity getEntity() { return entity; }
    public void setEntity(Entity entity) { this.entity = entity; }

    public String getTimeStart() { return timeStart; }
    public void setTimeStart(String timeStart) { this.timeStart = timeStart; }

    public String getTimeEnd() { return timeEnd; }
    public void setTimeEnd(String timeEnd) { this.timeEnd = timeEnd; }

    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }

    public Statistics getStatistics() { return statistics; }
    public void setStatistics(Statistics statistics) { this.statistics = statistics; }

    public List<TimelineEvent> getTimeline() { return timeline; }
    public void setTimeline(List<TimelineEvent> timeline) { this.timeline = timeline; }

    // ---- Nested DTOs ----

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Entity {
        private String type;   // ip | hostname | user
        private String value;

        public Entity() {}

        public Entity(String type, String value) {
            this.type = type;
            this.value = value;
        }

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }

        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Entity entity)) return false;
            return Objects.equals(type, entity.type) && Objects.equals(value, entity.value);
        }

        @Override
        public int hashCode() {
            return Objects.hash(type, value);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Statistics {
        @JsonProperty("event_count")
        private int eventCount;

        @JsonProperty("unique_dest_ips")
        private int uniqueDestIps;

        @JsonProperty("data_transfer_bytes")
        private long dataTransferBytes;

        public Statistics() {}

        public int getEventCount() { return eventCount; }
        public void setEventCount(int eventCount) { this.eventCount = eventCount; }

        public int getUniqueDestIps() { return uniqueDestIps; }
        public void setUniqueDestIps(int uniqueDestIps) { this.uniqueDestIps = uniqueDestIps; }

        public long getDataTransferBytes() { return dataTransferBytes; }
        public void setDataTransferBytes(long dataTransferBytes) { this.dataTransferBytes = dataTransferBytes; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class TimelineEvent {
        private String ts;
        private String index;

        @JsonProperty("event_type")
        private String eventType;

        @JsonProperty("source_ip")
        private String sourceIp;

        @JsonProperty("destination_ip")
        private String destinationIp;

        private String action;
        private String message;

        public TimelineEvent() {}

        public String getTs() { return ts; }
        public void setTs(String ts) { this.ts = ts; }

        public String getIndex() { return index; }
        public void setIndex(String index) { this.index = index; }

        public String getEventType() { return eventType; }
        public void setEventType(String eventType) { this.eventType = eventType; }

        public String getSourceIp() { return sourceIp; }
        public void setSourceIp(String sourceIp) { this.sourceIp = sourceIp; }

        public String getDestinationIp() { return destinationIp; }
        public void setDestinationIp(String destinationIp) { this.destinationIp = destinationIp; }

        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }

        public String getMessage() { return message; }
        public void setMessage(String message) { this.message = message; }
    }
}
