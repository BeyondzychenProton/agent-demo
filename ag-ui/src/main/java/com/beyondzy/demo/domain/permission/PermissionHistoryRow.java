package com.beyondzy.demo.domain.permission;

import lombok.Data;

import java.time.LocalDateTime;

/** 个人配置和通讯录批次历史的联合查询投影，不读取原始推送负载。 */
@Data
public class PermissionHistoryRow {
    private String id;
    private String changeType;
    private String action;
    private String target;
    private String actorName;
    private LocalDateTime gmtCreate;
    private String reason;
    private String beforeJson;
    private String afterJson;
}
