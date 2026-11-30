-- 在已应用 V7 的目标库手工执行一次；应用启动不自动修改表结构。
-- 岗位随用户完整快照同步，版本沿用 source_version；NULL 历史值按空列表读取。
ALTER TABLE app_directory_user
    ADD COLUMN posts_json JSON NULL COMMENT '当前有效岗位快照：postId、postCode、postName，一人可多岗' AFTER email;
