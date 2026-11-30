-- 手工执行一次，依赖V7。字段由满天星显式提供，不根据姓名、岗位或账号推断。
ALTER TABLE app_directory_user
    ADD COLUMN employee_no VARCHAR(64) NULL COMMENT '来源工号，可空，来源映射需满天星确认',
    ADD COLUMN employment_status VARCHAR(32) NULL COMMENT '来源在职状态，仅展示，不代替账号状态',
    ADD COLUMN groups_json JSON NULL COMMENT '来源组织分组名称列表';
