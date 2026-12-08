package com.beyondzy.demo.contract;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/** 原调用 metadata 中持久化的展示快照，执行状态不属于快照。 */
@Schema(description = "审批展示快照")
public record ApprovalPresentation(int schemaVersion, String origin, String generatedAt, String toolCallId,
        String turnId, Map<String, String> toolIdentity, long configVersion, String operationName,
        String impactText, List<Field> fields, boolean approvalBlocked, List<String> missingDetails,
        List<Action> actions) {
    public static final String METADATA_KEY = "app.approvalDisplay";
    public static final String METADATA_VERSION_KEY = "app.approvalDisplayVersion";
    public record Source(String type, Long seq, String path) {}
    public record Field(String key, String label, String displayValue, List<String> coveredArgumentPaths, List<Source> sourceRefs) {}
    public record Action(String id, String label, String decision, String reason) {}
    /** 一次读取的配置与版本，避免生成同一快照时混用两个版本。 */
    public record Settings(long version, ApprovalDisplayConfig config) {
        public static Settings defaults() { return new Settings(0, ApprovalDisplayConfig.defaults()); }
    }
}
