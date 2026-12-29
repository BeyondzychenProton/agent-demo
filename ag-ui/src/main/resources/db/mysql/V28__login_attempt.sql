-- 密码登录保护，成功或到期后清除，不改变账号启停状态。
CREATE TABLE IF NOT EXISTS auth_login_attempt (
    phone_hash CHAR(64) NOT NULL COMMENT '登录手机号摘要',
    failures TEXT NOT NULL COMMENT '滚动窗口内的失败时间戳（毫秒，逗号分隔）',
    locked_until DATETIME(3) NULL COMMENT '临时锁定截止时间',
    expires_at DATETIME(3) NOT NULL COMMENT '可清理时间',
    PRIMARY KEY (phone_hash),
    KEY idx_login_attempt_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='密码登录失败记录';
