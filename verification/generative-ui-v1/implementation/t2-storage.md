# T2 不可变产物与授权读取

审批基准：`0c9d8a9ef730449854fd2015d4a41a946ec88ce4`。环境：Windows 11、Microsoft OpenJDK 21.0.12.1、Maven 3.9.14，JUnit 临时工作区和 Mockito 目录身份，不连接共享数据库，不部署。

实现：用户数字目录与会话安全键映射；单 JSON 文件包含归属/执行键/正文/UTF-8字节与SHA-256；FileChannel.force 后同目录 ATOMIC_MOVE；64个固定条带锁覆盖同用户跨会话配额，锁表不增长。校验已登记归属、hidden、服务端能力，拒绝新会话认领；保存前后和读取后复核。保持单实例边界，无自动清理。

幂等比较执行键及正文hash、标题、摘要。同轮4件、会话50件/10MiB、用户100MiB。失败不覆盖或删除已有文件，损坏文件导致写入保守失败；本次临时残片只由本次finally清理，历史残片不读不扫删。路径逐级拒绝符号链接，文件元数据/摘要和schema逐次验证。

HTTP仅JSON正文，AuthRequests身份、404统一归属/缺失/隐藏，能力关闭与损坏503，no-store/nosniff，不开放CORS；没有直接HTML导航地址。生产service由ChatConfiguration按同一workspace/agentId和HtmlUiPolicy装配，默认拒绝准入。

验证命令（ag-ui）：

```powershell
mvn -B -ntp '-Dtest=HtmlArtifactServiceTest,HtmlArtifactControllerTest,HtmlArtifactStorageCostTest' test
```

原始日志：`t2-t10-test.log`。测试覆盖中文13字节、256KiB边界、无效UTF-16、幂等重启/冲突、同call并发只一文件、轮次/会话计数/会话字节/跨会话用户总量配额、A/B与同用户跨会话、未登记/hidden/路径、能力关闭、损坏/半文件、目录磁盘失败、提交后hide无成功收据，HTTP身份/响应头及固定错误。

结果：2026-12-11 09:35（Asia/Shanghai）组合11项、0失败、0错误、1跳过；其中T2为8项服务测试及2项HTTP测试，T10为1项受控成本测量。符号链接跳过不计为通过。初轮9项记录仍保留`t2-test.log`，组合新增用户总配额恢复用例。

本轮组合验证后自审补充目录服务异常固定映射与正long用户ID完整范围，补充同一用例断言；最终全量回归由集成责任任务记录，以上09:35结果不冒称包含该后续补丁。

自审：逐项检查新增文件的技术层包、中文职责注释、封闭原因枚举、HTTP Schema/Operation和错误边界；无DDL、SQL修改、无关重构及其他工作区文件暂存。保存事实与展示出口分离，由T3/T5统一消费；没有把客户端声明当准入。

限制：Windows当前用户无法创建符号链接，该场景有明确跳过记录，需要有权限的隔离环境补验；没有实测真实磁盘耗尽、ATOMIC_MOVE不支持的文件系统或OS级恶意文件系统并发替换。现有单实例并发与隐藏前后核对不保证追回已经交付浏览器的内容。测试临时目录自动清理；没有触碰真实工作区和数据。
