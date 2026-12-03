-- 回答版本与反馈是业务数据，不能随展示索引重建而丢失。
CREATE TABLE IF NOT EXISTS chat_answer_variant
(
    id           VARCHAR(80) PRIMARY KEY COMMENT '重写版本主键，同时标识本次生成任务',
    user_id      VARCHAR(64)  NOT NULL COMMENT '所属用户标识，用于隔离不同用户的回答版本',
    thread_id    VARCHAR(128) NOT NULL COMMENT '所属会话标识',
    message_id   VARCHAR(128) NOT NULL COMMENT '被重写的原始回答消息标识',
    turn_id      VARCHAR(128) NOT NULL COMMENT '原始回答所属的会话轮次标识',
    request_id   VARCHAR(80)  NOT NULL COMMENT '客户端幂等请求编号，同一会话内重复提交复用原生成任务',
    source_seq   BIGINT       NOT NULL COMMENT '原始回答在会话执行日志中的截止序号，限定重写依据的事实范围',
    source_hash  VARCHAR(64)  NOT NULL COMMENT '原始回答正文的SHA-256摘要，用于校验重写来源是否一致',
    model_name   VARCHAR(255) NOT NULL COMMENT '本次重写使用的模型名称',
    status       VARCHAR(24)  NOT NULL COMMENT '生成状态：PENDING待处理、RUNNING生成中、COMPLETED已完成、FAILED失败',
    body         LONGTEXT COMMENT '重写完成后的回答正文，仅用于展示，不替换原始会话上下文',
    error        VARCHAR(1000) COMMENT '生成失败时向用户展示的说明',
    gmt_create   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '记录创建时间',
    gmt_modified DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '记录更新时间，由应用维护',
    -- 保证同一用户、同一会话中的生成请求幂等。
    UNIQUE KEY uk_answer_request (user_id, thread_id, request_id),
    -- 按原回答查询已生成版本及生成状态。
    KEY ix_answer_versions (user_id, thread_id, message_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '回答重写版本与生成任务，独立于会话执行日志保存';

CREATE TABLE IF NOT EXISTS chat_answer_feedback
(
    id           VARCHAR(80) PRIMARY KEY COMMENT '回答反馈主键',
    user_id      VARCHAR(64)  NOT NULL COMMENT '反馈用户标识，用于隔离不同用户的评价',
    thread_id    VARCHAR(128) NOT NULL COMMENT '所属会话标识',
    message_id   VARCHAR(128) NOT NULL COMMENT '被评价的原始回答消息标识',
    version_key  VARCHAR(80)  NOT NULL COMMENT '被评价的回答版本：original表示原回答，其余为重写版本主键',
    rating       VARCHAR(8) COMMENT '评价：up表示赞、down表示踩、NULL表示取消评价，赞踩互斥',
    reason       VARCHAR(2000) COMMENT '点踩原因，可选；非点踩状态保存为空字符串',
    revision     BIGINT       NOT NULL DEFAULT 0 COMMENT '反馈并发修订号，每次有效更新递增，防止旧请求覆盖新状态',
    gmt_create   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '记录创建时间',
    gmt_modified DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '记录更新时间，由应用维护',
    -- 同一用户对同一回答版本仅保留一条当前评价。
    UNIQUE KEY uk_answer_feedback (user_id, thread_id, message_id, version_key)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '按用户和回答版本保存的赞踩反馈，与可重建展示索引分离';
