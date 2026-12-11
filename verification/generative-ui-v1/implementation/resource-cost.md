# T10 受控存储成本与尚缺证据

基线：`0c9d8a9ef730449854fd2015d4a41a946ec88ce4`，2026-12-11 Asia/Shanghai，Windows 11、Java21.0.12.1、Maven3.9.14。版本来源为本目录T2和T4/T5实现提交。此项是T10可实施的存储部分，不是完整成本或Gate2通过声明。

实际运行：`mvn -B -ntp '-Dtest=HtmlArtifactServiceTest,HtmlArtifactControllerTest,HtmlArtifactStorageCostTest' test`，11项0失败1跳过。原始日志`t2-t10-test.log`，原始结构化数据`t10-storage-cost.json`，测量夹具`HtmlArtifactStorageCostTest`；支持独立执行脚本`measure-storage.ps1`，每次新建时间戳目录、拒绝覆盖已有证据。样本仅内存生成模拟字符串，临时工作区/独立H2，Model.stream若被调用直接断言失败。

| 量（字节） | small | near-limit-escaped |
| --- | ---: | ---: |
| HTML UTF-8输入 | 31 | 262144 |
| Artifact文件 | 354 | 459065 |
| 工具参数JSON | 93 | 458800 |
| SQLite文件（前值均0） | 24576 | 1470464 |
| WAL观测值 | 0 | 0 |
| rm_raw.payload（当前字段和） | 1320 | 3277823 |
| rm_head.checkpoint | 1839 | 4523412 |
| rm_head.control | 64 | 64 |
| rm_item.payload | 475 | 475 |
| rm_block.body | 0 | 0 |
| 分片数 | 15 | 16 |
| 每次投影后raw字节累加 | 15125 | 20985416 |
| 每次投影后checkpoint字节累加 | 20927 | 28134266 |

测前各rm字段均0。未终结调用保留源标记于checkpoint，展示页不含该标记；source保留是S2契约。两样本重复保存/读取后字段、SQLite和Artifact字节未增长。rm_content仅映射，两样本0行；rm_raw2行、rm_head1行、rm_item1行、rm_change1行、rm_block0行，完整计数在JSON。

这些是受控model/chunk经真实日志与投影的开放调用测量。没有经过真实提供方/Harness生成请求，没有记录request/prepared或完整tool result/final answer结束态；不能据此推出最终每轮总成本。当前事件组装写入SQLite，H2只测UTF-8字段逻辑量，累加列是各次提交后字段快照总和，不是OS写IO或InnoDB实际写放大。WAL=0表示本次观测没有对应文件，不表示SQLite永远无WAL成本。

该近上限高转义样本参数458800B超过T4候选320KiB流式预算：直接调用存储用于文件上限试验，不代表真实生成可越过预算保存。实际生成应受更小的token/流式预算约束。数据证明不能把256KiB文件限额当总会话磁盘限额。保持原预算上限及进程tracing互斥，不扩大预算。后续真实提供方、数据库、浏览器证据缺失时保持生成安全门禁，不为追求上限放宽。

`storage-cost.sql`为隔离MySQL只读人工测量脚本，本轮未连接或执行。未测：MySQL/InnoDB物理页与索引、binlog、备份、SDK请求/后续上下文token、memory exporter/HTTP接收端观测、多帧/无限循环/连续尺寸消息宿主资源。浏览器实验由T7/T8记录，不能拿本表替代。以上缺口使T10完整验收及Gate2仍待补证。

保留策略待产品/运维确认：SessionLog、Artifact、ReadModel内部恢复/展示副本、数据库日志及备份分别指定期限、删除责任、原子备份恢复一致性。期限未定，不自动删除或增加GC；阻断Gate3。成本未证实前不承诺单用户物理磁盘=100MiB，配额仅是产物正文预算。

自审：未连接真实资源、未加入后台任务/监控平台/DDL；夹具走实际服务和投影但不冒充真实模型链路。脱敏证据只有计数/字节/固定模拟标记真假，不提交正文和凭据。脚本从自身路径定位仓库、不覆盖历史结果。测试临时目录由JUnit清理。
