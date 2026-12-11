# T1 默认关闭与协议
审批基线：0c9d8a9ef730449854fd2015d4a41a946ec88ce4。
实现：独立HTML能力、提交字段、原请求metadata重试复用、全关默认、生产准入默认拒绝，generation与Langfuse进程级互斥。
验证：`mvn -B -ntp -Dtest=HtmlUiPolicyTest,OpenUiTurnTest test`，6 tests，0失败。原始输出见t1-tests.log。
自审：OpenUI原字段与旧构造器保留；HTML不继承通配用户；H5拒绝；生产未装测试准入。未执行真实模型和生产部署。
ChatController提交字段一行由T3公共出口任务统一提交。前端构建在T6集成后汇总，缓存撤销也在T6接入。
