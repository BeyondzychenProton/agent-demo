-- 只读分享快照与会话日志分离；每个用户的每个会话保留一条当前分享。
CREATE TABLE IF NOT EXISTS chat_share (
 id VARCHAR(80) PRIMARY KEY COMMENT '分享记录主键',
 user_id VARCHAR(64) NOT NULL COMMENT '创建者用户标识，管理操作校验归属',
 thread_id VARCHAR(128) NOT NULL COMMENT '来源会话标识，不作为公开访问凭证',
 share_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '加密安全随机分享码，持有链接即可只读查看',
 snapshot_json LONGTEXT NOT NULL COMMENT '服务端提取的标题、截止水位及用户问题和原始最终回答快照',
 status VARCHAR(16) NOT NULL COMMENT 'ACTIVE有效、REVOKED已停止',
 revision BIGINT NOT NULL DEFAULT 1 COMMENT '管理操作并发修订号，防止迟到请求覆盖新分享',
 request_id VARCHAR(80) NOT NULL COMMENT '最近一次成功发布的幂等请求编号',
 gmt_create DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
 gmt_modified DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '本次快照发布时间或停止时间，由应用维护',
 UNIQUE KEY uk_share_thread (user_id, thread_id),
 UNIQUE KEY uk_share_key (share_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='可撤销的会话只读分享快照';
