-- 手动一次性执行。先升级全部登记写入者，停写并核实重复、隐藏及未登记日志，详见 office-image/README.md。
-- 保留 V3 联合唯一键。存在冲突时让 DDL 失败，禁止自动删除或合并历史。
ALTER TABLE agent_session ADD UNIQUE KEY uk_agent_session_id (session_id);
