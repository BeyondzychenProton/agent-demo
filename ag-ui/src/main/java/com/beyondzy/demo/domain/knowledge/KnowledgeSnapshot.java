package com.beyondzy.demo.domain.knowledge;

import java.time.LocalDateTime;

/** 一次目录刷新。FAILED 仅更新刷新失败标志，UNAVAILABLE 由明确的来源失效触发。 */
public record KnowledgeSnapshot(long id, long snapshotVersion, long revision, Status status,
        String name, String description, Long documentCount, LocalDateTime sourceUpdatedAt) {
    public enum Status { AVAILABLE, UNAVAILABLE, FAILED }
}
