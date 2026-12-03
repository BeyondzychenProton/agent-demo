-- 按项目既有流程手动执行；已有会话保持原有的持久 Cookie 行为。
ALTER TABLE auth_session ADD COLUMN remember_me TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否保留登录状态';

CREATE TABLE IF NOT EXISTS auth_login_captcha (
    id VARCHAR(32) NOT NULL COMMENT '随机验证码编号',
    answer_hash CHAR(64) NOT NULL COMMENT '编号与验证码答案的 SHA-256 摘要',
    expires_at DATETIME(3) NOT NULL COMMENT '过期时间',
    PRIMARY KEY (id),
    KEY idx_login_captcha_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='短期一次性登录验证码';
