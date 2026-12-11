# Generative UI Engine V1.0 Gate 2 功能验收报告

日期2026-12-11。审批基准 `0c9d8a9ef730449854fd2015d4a41a946ec88ce4`；目标分支 `cursor/Generative-UI-Engine`。

**Gate 1 已按本轮授权解除；Gate 2 未通过/待补证；Gate 3 未通过、生产全关。** 本次提交工程实现和可复查证据，不将脚本模型、合成HTML或自签浏览器实验称为真实产品/生产验收。

## 任务与提交

| 任务 | 实现提交 | 交付与状态 |
| --- | --- | --- |
| T1 能力与互斥 | 56ad3e8、8bfa478 | 默认全关、HTML独立协议、重试metadata固定；生产准入拒绝，tracing互斥 |
| T2 存储与读取 | b0609f6 | 不可变文件、原子写、配额、幂等、归属/hidden、授权JSON读取 |
| T3 安全出口 | 95e7a18 | 新投影写前过滤、旧HTTP/SSE/AGUI及详情失败关闭；保留raw/checkpoint/control，无历史复杂迁移 |
| T4 资源接缝 | a6113b0、8bfa478 | SDK脚本流/实际Harness预算与上游取消通过；真实提供方/内存峰值待证 |
| T5 工具与上下文 | 8bfa478 | 真实Harness脚本链一次保存、小收据引用、后续请求压缩；原日志保留 |
| T6 消息展示 | 3d216b1、31185e2 | 严格AST、HTML-only/混排、完成态、全量读取、变体/撤销/迟到拒绝；全量富解析预算256KiB |
| T7 双层Preview | 97e1dba | 固定壳、双层sandbox、逐跳source/token有限协议、主题不重建、本地交互 |
| T8 准入专项 | bc95012 | 有限实验完成；候选否决，未接生产。报告可伪造且报告能带出模拟URL内容 |
| T9 分享/重写 | e44e312 | 新旧分享、复制、独立重写均文字降级；捕获模型输入/输出回归 |
| T10 成本/资源 | 2468c48、96d52d4 | 存储副本/尺寸/双帧/挂卸实测；完整成本、恶意资源受控恢复待证 |
| T11 功能与兼容 | 2b6746c及本报告提交 | 自动化工程回归；真实模型最小矩阵未完成 |
| T12 生产审批 | 2673b52（仅交接文档） | 未获生产授权，不部署、不灰度、不启用 |

## 关键验证

- `mvn -B -ntp package`：264项，0失败、0错误、4跳过，BUILD SUCCESS；包含完整test，未skipTests。见 `backend-package.log`。跳过为缺少隔离MySQL配置的既有集成测试及Windows符号链接权限测试，不能视为相应平台已验收。
- `npm test`：122/122通过；`npm run build`包含tsc并成功，见 `frontend-all-tests.log` / `frontend-build.log`；长正文最终变更再次构建见`t6-completion-build.log`。
- 最终生产JAR检查无测试服务器/模型/测试数据库装配，只有固定htmlui Prompt与Preview壳，见`package-isolation.txt`。
- 兼容浏览器最终复验：5/5通过（46.1s），见`t11-compatibility-final.log`及`t11-compatibility-browser.md`。修正测试seed完成事实、过时审批动作定位和完成回执预期，未改生产审批行为。

- `t1-tests.log`：6项初轮策略/OpenUI验证。
- `integration-first.log`：36项第一轮综合回归通过。
- `t3-t9-final.log`：13项安全/恢复/HTTP/SSE/重写短测通过；最终package再次覆盖。
- `t2-t10-test.log`及`t10-storage-cost.json`：11项0失败，Windows符号链接权限1跳过；完整用户配额夹具、存储逻辑/物理边界。
- `t6-completion-browser.log`：6项独立HTTPS浏览器通过，真实TranscriptItem/AssistantAnswer入口、完整长正文、混排/变体、本地计算、主题、尺寸、撤销和预算。固定合成HTML只证明renderer。
- `admission-report.md`及时间戳results：30秒有限对照，触发两个明确否决后按停止条件结束，不进行无限技术探索。

## 自审、失败及修复

公共能力/模型/Toolkit文件由主任务统一集成；其他任务按文件责任并行。后端Maven改为串行；浏览器回归使用独立输出目录，保留初轮共享产物目录冲突证据，不拿该轮失败作成功证明。

初轮 `backend-all-tests.log` 260项出现3失败1错误：完成夹具默认RUNNING、旧夹具错误写入rm_change不存在列，以及HTTP实际泄露。前两项按真实契约修夹具并补RUNNING保留断言；泄露根因为无名片段覆盖工具名后聚合arguments未保护，修为身份未知默认拒绝，HTTP/SSE与恢复测试复验。没有弱化源码保护断言。

独立审查发现历史callId重复可能跨工具压缩和RUNNING提前终结，改顺序对象配对并补测试；双token字段冲突默认拒绝。新投影在HITL decorate之后、分块之前统一过滤；旧详情不可用于取回内部正文。raw/head/control未被摘要替换，不删除历史恢复事实。

原始Maven/Vite日志的日志器尾空格保持原样；源码及测试差异通过git diff --check。没有更新依赖、DDL或执行数据库迁移。

## Gate 2 未完成项（不得宣称全部产品已交付）

1. 未提供专用于本次实验、可证明隔离的真实模型验收配置/凭据及人工安全核验环境。本轮只运行脚本模型/固定模拟HTML；未运行application-local或真实会议业务。普通问答/纯文字、趋势自主选择重复、两个真实计算器、真实提供方token参数/取消/日志增长的T11矩阵待做。
2. 真实MySQL/InnoDB、binlog、备份的物理成本未测；SDK prepared请求和后续上下文token/请求字节未完整计量。SQLite/Artifact是实际文件字节，H2及快照累加仅逻辑量，不能外推总物理成本。
3. 浏览器300条尺寸、2可见frame和5轮卸载通过，不证明无限循环/不受限内存分配的组件级恢复或硬CPU/内存隔离。此项仍阻断Gate2；保持能力关闭。
4. 完整观测导出/HTTP错误接收端敏感标记矩阵尚未动态取证；默认Langfuse进程互斥已实现，不能以互斥单测替代所有数据保护验收。

T8拒绝不阻塞上述独立模块研发，但后续真实不可信HTML执行必须先有经安全核验的隔离实验环境；生产无任何绕过开关。完整目标可信HTTPS/代理/浏览器矩阵、保留期限与责任、灰度/回退演练归Gate3，详见production-gate.md。期限未确认，不自动清理。

## 工作区与交接

保留既有journal.sqlite3、.gitignore、ApprovalBar、两份审批e2e及meeting-booking ZIP，不纳入实施提交。未部署、未写真实会议/MCP、未开启生产HTML。所有源代码/证据提交推送到指定分支后交ChatGPT独立审查；本报告不自授Gate2或Gate3通过。


## 真实浏览器验收补充（2026-12-11）

用户启动前后端并登录后，已直接在侧边栏`localhost:5173`使用真实模型完成3个样本，见[live-2026-12-11/REPORT.md](live-2026-12-11/REPORT.md)及最小原始输出。纯文字、Markdown趋势、刷新恢复和复制获得真实证据；计算器生成了无效OpenUI，真实交互失败。当前HTML能力响应关闭，4次模型请求均无HTML工具，因此HTML完整链路仍未验收。不能再将“没有真实模型配置”笼统用于此当前环境：已可调用真实模型，但**独立隔离HTML执行环境与认可的测试装配仍缺失**。原报告早先时点未验证事实保留。


### 计算器问题修复补充

随后按用户授权修复OpenUI目录的数值函数语法，发布兼容目录r5；当前页面真实模型生成计算器并完成100→104→117→100交互，日志确认本地操作不新增模型/工具调用。前端124项、相关后端18项与浏览器2项回归通过，见[live-2026-12-11/calculator-fix.md](live-2026-12-11/calculator-fix.md)。这解决上述OpenUI计算器失败，不改变HTML工具仍关闭、独立HTML安全与功能证据尚缺的门禁结论。
