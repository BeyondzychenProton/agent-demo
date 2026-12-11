-- 仅供已经证明隔离的 MySQL 验收库人工执行；本次未连接/执行。
-- 不输出正文，不创建表，不修改数据；OCTET_LENGTH 是字段逻辑字节而非物理磁盘成本。
START TRANSACTION READ ONLY;
SELECT DATABASE() AS isolated_database, VERSION() AS mysql_version;
SELECT 'rm_raw.payload' AS field, COUNT(*) AS rows_count,
       COALESCE(SUM(OCTET_LENGTH(payload)), 0) AS logical_bytes FROM rm_raw
UNION ALL SELECT 'rm_head.checkpoint', COUNT(*), COALESCE(SUM(OCTET_LENGTH(checkpoint)), 0) FROM rm_head
UNION ALL SELECT 'rm_head.control', COUNT(*), COALESCE(SUM(OCTET_LENGTH(control)), 0) FROM rm_head
UNION ALL SELECT 'rm_item.payload', COUNT(*), COALESCE(SUM(OCTET_LENGTH(payload)), 0) FROM rm_item
UNION ALL SELECT 'rm_block.body', COUNT(*), COALESCE(SUM(OCTET_LENGTH(body)), 0) FROM rm_block;
SELECT 'rm_content' AS mapping_table, COUNT(*) AS rows_count FROM rm_content
UNION ALL SELECT 'rm_change', COUNT(*) FROM rm_change;
ROLLBACK;
-- binlog、备份、InnoDB页与索引、WAL/SQLite和工作区文件需分别在隔离环境测前/测后，不能相加冒充已测。
