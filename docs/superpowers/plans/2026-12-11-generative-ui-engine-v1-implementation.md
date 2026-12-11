# 智慧大脑 Generative UI Engine V1.0 实施计划

日期：2026-12-11。状态：实施计划待审批；尚未实施业务功能。本文供后续 Codex 按任务编码、测试和提交，并供 ChatGPT 独立工程审批。计划中的新增文件、命令和通过标准不是已经完成的验证。

## 1. 目标、审批基线与范围

基线仓库 `BeyondzychenProton/agent-demo`，分支 `cursor/Generative-UI-Engine`，源码与设计基准 `3403ee8aced2989a9677eaa6e33e8f4c79f3e8a8`。

- [已批准详细设计](../specs/2026-12-10-generative-ui-engine-v1-detailed-design.md)：技术契约主来源，尤其 §5–9、S2 修订和资源/观测补充。
- [安全专项报告及证据](../../../verification/generative-ui-v1/REPORT.md)：已测边界，不等于产品验收；同目录 `connection-results.json` 等保留为历史，后续不覆盖。
- 最新审批依据为用户 2026-12-11 本轮实施计划任务：概要、详细设计主体、S2 和 HTML Runtime 路线正式通过；允许进入正式实施计划，客户端准入成为实施专项及生产强制门禁。

**适用顺序**：上述最新审批替代详细设计 §11、历史报告和 Notion 任务中“S1 未关闭不得制定实施计划/开展独立模块研发”的阶段限制；其余安全、权限、数据与资源约束不变。保留旧文档原验收时的事实，不借本次计划重写历史。Gate 1 已通过，Gate 2、Gate 3 均未通过。本轮只交付本文件，不执行正式业务编码、模型验收或部署。

目标链路：真实模型自主选择表达方式 → 专用 `save_html_artifact` → 不可变工作区产物 → 完整正式回答引用 → 授权读取 → 双层 Preview 本地 JS 交互。Markdown/OpenUI 继续工作；普通问答不强制生成 HTML。

保持同一 AgentScope Harness/Middleware/Toolkit、SessionLog、ReadModel、SSE、权限体系；不新增微服务、UI Agent、生成框架、通用文件/Shell 工具、业务事件桥、独立面板或 V2/V3 能力。不为消除内部副本重构 ReadModel。实施文件遵循本分支分层，不迁移到其他分支的模块蓝图。

## 2. 当前仓库事实与开工检查

### 2.1 本轮已核对的事实

本地 HEAD 与远端目标分支均为基准 SHA。当前有以下既有未提交内容，本次不修改、不暂存、不纳入提交：`.agentscope/workspace/6/.agentscope-runtime/journal.sqlite3`、`.gitignore`、`frontend/src/components/ApprovalBar.tsx`、`frontend/tests/e2e/approval-generic.spec.ts`、`frontend/tests/e2e/approval-inline.spec.ts`、未跟踪 `meeting-booking-1.0.2.zip`。

实际后端是 `ag-ui/`，前端是 React/Vite `frontend/`；本分支无 `backend/`、`formal-web/` 实施入口，未找到 GLOSSARY.md、局部 AGENTS.md 或 claude-skills 目录。以根 AGENTS.md、README、实际源码及详细设计为准，不编造缺失指针。AgentScope 固定 `2.1.0-BETA1`、Java 21、Spring Boot `4.0.4`；前端依赖以 package-lock.json 为准。无 Maven wrapper；README 使用 `mvn`。前端无 `typecheck` 脚本，`npm run build` 已包含 `tsc --noEmit`。

Notion Operating Guide 0.0.6 已读取（页面返回 deleted 标记，不恢复它）；启用技能列表已获取，相关任务已检索。任务页仍是此前“暂停、等待安全决策”，本轮明确指令优先。本文件保留新的阶段决定，仓库实施计划不另复制到 Notion。

以下 Java 路径缩写 `J/` = `ag-ui/src/main/java/com/beyondzy/demo/`，`JT/` = `ag-ui/src/test/java/com/beyondzy/demo/`；资源 `R/` = `ag-ui/src/main/resources/`；前端 `F/` = `frontend/src/`。后文“新增”是拟实施范围，其他为已存在文件。

| 责任与真实接缝 | 已核对源码/符号 | 实施影响 |
| --- | --- | --- |
| 模型与 Harness 装配 | `J/config/chat/ChatConfiguration.java::sessions`；`J/session/ChatSessions.java` 构造器、submit、轮次 metadata 恢复 | 保留禁用通用工具；工具命名冲突、轮次隔离和重试沿原路径加入 |
| 现有 UI 能力 | `J/config/chat/OpenUiTurnMiddleware.java::onAgent/onSystemPrompt/onModelCall`；`J/web/chat/OpenUiCapabilitiesController.java::capabilities` | OpenUI 当前多处“仅使用Markdown”会冲突；只调整能力范围措辞 |
| 工具可信输入 | `J/tools/OpenUiCatalogTool.java::callAsync/checkPermissions` | 可复用 RuntimeContext 取法；不可复用 readOnly=true 和无条件 allow |
| 所有权与隐藏 | `J/session/SessionAccess.java::assertOwnedOrNew`、`ChatSessions.assertAccessible`；`J/service/session/impl/AgentSessionServiceImpl.java::hide/sidebar/findUserId` | 原校验允许新会话，且 hide 只写侧栏；Artifact 必须额外要求已登记 owned、未 hidden |
| 展示持久化 | `J/readmodel/ProjectionService.java::syncUnsafe` → `ThreadViewAssembler.item/toolCard` → HITL decorate → `ReadModelStore.commit/preview` | 在分块之前摘要；decorate 之后复核，避免审批投影重新带回参数 |
| 派生格式恢复 | `ChatItems.CHECKPOINT_FORMAT`、`ProjectionService.commands/load`、`ReadModelStore.invalidate`、`J/service/readmodel/impl/ReadModelPersistenceServiceImpl.java::invalidate` | 现有 invalidate 同时删除 raw/head；不能直接调用后声称 raw/checkpoint 原样保留，见 T3 |
| 兼容出口 | `J/web/chat/ChatController.java::snapshot/stream/view/viewEvents`、`J/agui/impl/AguiServiceImpl.java::messages/connect/run` | 当前 OpenUiCatalogExposure 主要清目录结果，不能当作 HTML 参数保护已具备 |
| 重写与分享 | `J/service/chat/impl/AnswerActionServiceImpl.java::regenerate/rewrite`、`ChatShareServiceImpl.java::publish/html/renderSharedMessage`；`ChatSessions.shareSnapshot` | 独立模型调用必须单独处理；新旧分享快照均需文字降级 |
| 前端入口 | `F/components/WindowedTranscript.tsx`、`openui/OpenUIReply.tsx::OpenUIReply/Code`、`openui/answerDisplay.ts::renderEligible/resultEligible` | 当前仅 OpenUI 围栏触发富展示；HTML-only 也需接入，HTML 不能套用 OpenUI 流式资格 |
| 提交与能力 | `F/components/openui/capabilities.ts::currentUiDeclaration/clearUiCapabilities`、`F/readmodel/threadStore.ts`、`submitMessage.ts` | 从声明到 HTTP 字段必须贯通，重试固定本次已接收 metadata |
| tracing | `J/config/langfuse/LangfuseTracingConfiguration.java`、`LangfuseSpanEnricher.java::onAgent/onModelCall/onActing` | 项目 Enricher 真正收集内容；先实施进程级互斥，不能只缩短 span 属性 |

### 2.2 每个实施任务的共同前置与提交约定

1. 运行 `git status -sb`、`git rev-parse HEAD`、核对当前任务依赖提交与远端目标；保留他人改动。需要隔离时用独立工作树，不切换或清空共享工作区。
2. 阅读任务范围源码及测试；若基线漂移，核对具体差异再实施，不能用本计划覆盖新契约。每个 T 任务可独立测试、提交；T3 的兼容出口可在同任务内拆成两个顺序提交，但对外开放前必须全部合入。
3. 测试用临时工作区、H2/专用隔离 MySQL、脚本模型和受控接收端。确认测试脚本不会连接共享业务资源；不复用未知已运行服务。真实模型仅用模拟业务数据，凭据不写入证据。
4. 提交内容包含实现、针对性回归和必要说明；证据统一放 `verification/generative-ui-v1/implementation/`（新增），按任务/日期命名，记录 commit、命令、退出码、环境与未测项。测试 HTML 只能含模拟数据。
5. 本文任务完成是代码层完成；生产开关保持关闭，直到 Gate 3。若源码要求改变既定架构，提交具体冲突及最小方案审批，不先扩大实现。

## 3. 依赖、阶段与代码所有权

| 任务 | 模块 | 硬依赖 | 可交付结果 |
| --- | --- | --- | --- |
| T1 配置、能力与观测拒绝 | A/F | 基线 | 默认关闭、兼容协议、进程级 tracing 互斥 |
| T2 Artifact 存储与授权读取 | B | T1 | 可独立验证的不可变存储与 JSON API |
| T3 S2 展示及兼容出口保护 | C | T1；采用 T2 收据契约即可先开发 | 所有展示出口无原始参数，恢复副本保留 |
| T4 SDK 输出/累积/取消接缝 | F | T1 | 隔离动态证据及实际预算控制 |
| T5 Tool、Prompt、模型副本压缩 | A/B/C | T2、T3、T4 | 模型到产物到安全消息的后端闭环 |
| T6 Directive 与真实展示入口 | D | T1；与 T2 API 契约对齐 | 完成态、混合展示、占位/加载控制 |
| T7 双层 Preview 与本地交互 | D/F | T2、T6 | 隔离环境运行时闭环 |
| T8 客户端准入专项 | E | 基线即可探针；接入依赖 T1、T7 | 有限实验、明确成功或失败结论及专项审批包 |
| T9 重写、分享、复制、恢复边界 | C/D | T3、T5、T6 | 补齐对外文字出口和历史场景 |
| T10 成本与故障治理 | F/B/D | T2–T7、T9 | 实测资源账本、异常隔离、保留策略输入 |
| T11 产品与兼容验收 | G | T5、T7、T9、T10 | Gate 2 证据包；准入拒绝行为必须覆盖 |
| T12 目标环境、灰度与回退 | E/G | T8 专项认可、T11、保留策略确认 | Gate 3 审批包；最终审批前不生产开启 |

实施顺序：先 T1；随后 T2/T3/T4、T6 解析部分和 T8 探针可并行；集成 T5 与 T7，建立仅模拟数据的最小端到端链路；再 T9/T10/T11 收口；T8 若获认可则接入正式准入，再 T12。最小闭环不是 Gate 2，不允许用它跳过后续治理。

代码所有权按任务划分，不要求启动多 Agent：T1 统一修改 ChatConfiguration、能力 API/声明与提交 DTO；T2 只拥有存储/读取；T3 拥有 readmodel、兼容出口；T4 拥有预算控制；T5 在 T1/T4 合入后统一修改 ChatSessions、HTML middleware 及工具装配。T6 统一拥有 WindowedTranscript/OpenUIReply/answerDisplay，T7 只实现 htmlui 运行时并通过 T6 接口接入。T9 对上述入口的改动必须排在 T3/T6 后。T8 先只写 verification 探针，不与运行时同时改文件；审批后由 T1/T7 责任任务顺序接入，不各自建立一套能力状态。

**安全与研发解耦**：T8 不阻塞 T2–T7、T9–T11 的隔离研发。准入未获认可时，生产允许客户端集合为空；所有测试“准入成功”替身仅存在于测试装配，生产包不含 bypass、debug query 或强制 supported 入口。真实模型输出即使来自模拟数据也属不可信代码；在尚未确认安全的环境只能存储/检查，不执行。完整功能演示应在完成该浏览器/环境隔离安全复核的实验环境进行，报告标注“实验环境人工核验，不是生产自动准入”；环境尚未核验则 Gate 2 保持待验收，不假报闭环完成。

## 4. 具体实施任务

### T1 — 默认关闭、轮次协议与 tracing 互斥

**目标/依赖**：建立 A/F 的共同契约；仅依赖基线。

**文件范围**：新增 `J/config/chat/HtmlUiPolicy.java`；修改 `J/config/chat/ChatConfiguration.java`、`R/application.properties`、`J/web/chat/OpenUiCapabilitiesController.java`、`J/web/chat/req/SubmitTurnRequest.java`、`J/web/chat/ChatController.java`、`J/session/ChatSessions.java::submit`；前端修改 `F/components/openui/capabilities.ts`、`F/readmodel/threadStore.ts`、`submitMessage.ts` 的提交类型/序列化。新增 `JT/config/chat/HtmlUiDefaultsTest.java`、`JT/session/HtmlUiPolicyTest.java` 和 `frontend/tests/htmlUiPolicy.test.ts`。

**步骤**：

1. 添加 `chat.html-ui.generation-enabled/render-enabled/pc-enabled/h5-enabled`，全部默认 false；`rollout-user-ids` 默认空，不继承 OpenUI 的 `*`。policy revision 与 HTML 能力独立。
2. 能力响应增加可选 `htmlUi:{version,generationEnabled,renderEnabled,policyRevision}`，保持旧字段；提交增加可选 `html_ui_version`。后端重算用户、版本、channel、开关及已认可准入条件；未知/缺失不接受 HTML 能力。客户端声明不是安全凭证。
3. 可信 metadata 在接受新请求时固定，重试/恢复复用原决定；新轮次未声明不继承。工具执行重新检查开关和会话。能力撤销清前端声明、读取缓存和 frame；30 秒/focus 刷新复用现有机制，不承诺服务端热配置。
4. 实施整个进程 `generation-enabled=true && langfuse.enabled=true` 拒绝启动/启用；不因当前用户不在灰度绕过。此轮保留互斥，不开发复杂 tracing 脱敏平台。错误不打印配置秘密或 HTML。
5. T8 尚未完成时正式策略默认拒绝准入；预留一个局部判定接缝供后续接入，不新建认证框架。测试可注入认可/拒绝结果，但不会进入生产装配。

**验证/验收**：运行 C1 的 `HtmlUiDefaultsTest,HtmlUiPolicyTest`，C2 的 `htmlUiPolicy.test.ts`；覆盖 HTML/OpenUI 开关四种组合、旧请求、未知版本、用户切换、重复 request、恢复、无准入、完整 tracing 组合启动失败。仅 HTML 关闭不得改变 OpenUI 行为。检查构建产物不包含测试 bypass。

**失败/回退**：任一判定异常为 disabled；回退新增可选字段时旧前端继续工作。保留 HTML 全关配置，不为测试启用生产功能。

### T2 — 不可变 Artifact、幂等与授权读取

**目标/依赖**：B 完整存储边界；依赖 T1，不等工具接入才验证。

**文件范围**：新增 `J/service/chat/HtmlArtifactService.java`、`J/service/chat/impl/HtmlArtifactServiceImpl.java`、`J/web/chat/HtmlArtifactController.java`；必要小型 DTO 放同责任范围，不另建通用存储平台。复用 `UserWorkspaceLog` 的用户根映射、`AgentSessionService.findUserId/sidebar`，在 ChatConfiguration 装配。新增 `JT/service/chat/HtmlArtifactServiceTest.java`、`JT/web/chat/HtmlArtifactControllerTest.java`。

**步骤**：

1. 使用服务端 owner/session 键，路径 `<workspace>/<user>/artifacts/<session>/<32位小写hex>.json`；同文件保存 schemaVersion=1、归属、runId/toolCallId、标题摘要正文、bytes/hash/createdAt。拒绝路径穿越、符号链接逃逸、恶意 ID 和不匹配元数据；不配置静态映射。
2. UTF-8 验证 html 1–256KiB，title 1–80、summary 1–500；临时文件写完并 flush，同文件系统原子 rename 后成功。atomic move 不支持/磁盘满直接失败，不退化成暴露半文件的写法。
3. 可信 `(owner,session,runId,toolCallId)` 幂等：同正文摘要返回同一收据，不同正文冲突；每会话 50 件/10MiB，每轮 4 件，每用户 100MiB，锁内校验。用户级锁覆盖跨会话并发额度，避免无界锁表；小目录扫描，不加数据库索引。具体预算由 T10 实测决定是否下调。
4. `GET /api/sessions/{sessionId}/html-artifacts/{artifactId}` 返回 JSON `{artifactId,title,summary,html,sha256,bytes}`，每次校验登录用户、已登记会话归属、未隐藏及文件内 owner/session/id。不能仅调用 assertOwnedOrNew。401 未登录；跨用户、跨会话、不存在、隐藏统一404；render关闭503；损坏受控不可用。no-store、nosniff、无开放 CORS、无 HTML 直接执行 URL。
5. 保存前后与 hide 并发核对：hide 生效后不再返回正文或新的成功保存收据；已产生文件可保留计配额但不可读。孤儿产物不自动 GC，物理删除等待保留策略确认。暂存残片不可读/不参与幂等命中，恢复只清本次可确认的残片，不扫描删除历史。

**验证/验收**：C1 `HtmlArtifactServiceTest,HtmlArtifactControllerTest`；临时目录和测试用户 A/B、同用户两会话覆盖大小边界、中文 UTF-8、并发配额、重复/冲突、重启、半文件、摘要损坏、磁盘失败、符号链接、hidden 竞争。重复请求只产生一个正式文件；读取不创建/认领会话；错误不包含源码/物理路径。

**失败/回退**：失败返回受控原因并 Markdown 降级；不删除旧产物凑额度。代码回退时保留不可变文件，关读取与生成；恢复版本不认识 schema 时安全拒绝。

### T3 — S2 展示投影、旧版本与所有兼容出口

**目标/依赖**：C 的数据保护，先于真实工具接入；依赖 T1，输入/收据按 T2 契约。

**文件范围**：新增局部 `J/readmodel/HtmlArtifactExposure.java`；修改 `ThreadViewAssembler.java::toolCard/pending`、`ProjectionService.java::syncUnsafe`、`ReadModelStore.java::content/page/changes` 的必要防护、`ToolResultResolver.java::resolve`；修改 `J/web/readmodel/ReadModelController.java`、`J/web/chat/ChatController.java`、`J/agui/impl/AguiServiceImpl.java` 及其实际事件适配调用者。旧派生格式处理涉及 `J/service/readmodel/ReadModelPersistenceService.java`、`impl/ReadModelPersistenceServiceImpl.java`、`J/mapper/readmodel/ReadModelMapper.java`，仅做所需失效操作，不改 DDL。新增 `JT/readmodel/HtmlArtifactExposureTest.java`、`HtmlArtifactRecoveryTest.java`、`JT/web/chat/HtmlArtifactExitTest.java`。

**步骤**：

1. 对精确工具名 `save_html_artifact` 及可信 turn/call 配对生成白名单摘要。生成参数、input、content JSON、progress、error、HITL payload 都不能带正文；片段尚未可解析也不外发。未知调用身份的工具参数片段先不公开，按日志事实定位后输出摘要；不扫描任意业务结果中的同名字符串误删正常数据。
2. 在 `ThreadViewAssembler` 转换展示副本；ProjectionService 的 HITL decorate 后再核对，保证进入 `ReadModelStore.preview` 前已安全。rm_item/rm_block 及 rm_change 续读无源码；rm_content 是块映射，不误当正文表。ToolResultResolver 仅输出经验证的小收据。
3. 保留 SessionLog、rm_raw、rm_head.checkpoint 和必要 control 的原始恢复数据，不能在 ChatItems.apply 或原 Msg 上破坏性脱敏。复用局部摘要函数，不写通用递归“删除 html 字段”框架。
4. 明确处理旧展示版本：当前 `invalidate` 会删除 raw/head，不可直接用它实现“保留内部恢复副本”。以现有 generation/cursor 失效机制为基础，增加最小的**展示派生数据重建操作**：保留 raw/checkpoint/control/执行水位，清或隔离旧 item/content/change/pending 展示版本、更新展示 generation，再从已有 raw 重建安全 view；在同一事务/受控重建状态下阻止旧游标和旧 contentVersion 访问。不得为此迁移恢复协议或新增第二套事实存储。若现有结构无法安全完成，先对 Artifact 旧详情默认拒绝并提交具体接缝问题，不删除内部事实来强行通过。
5. 覆盖 `/api/v2/threads/{id}/view/events/items/{itemId}/content/tool-results/{toolCallId}`（按实际独立路由）、interactions；旧 `/api/sessions/{id}`、`/stream`、`/api/threads/{id}/view`、`/view/events`；AG-UI messages/connect/run。SSE 重连从参数中途开始也要用可信历史 seed，保持游标、状态、call id 和工具配对。不能只保护新 v2 或默认前端。
6. 校验 DisplayViewStore/兼容快照出口：内部缓存可以用于恢复，出网前必须走同一摘要边界。通过 HTTP 实测而非仅比较 React DOM。

**验证/验收**：C1 `HtmlArtifactExposureTest,HtmlArtifactRecoveryTest,HtmlArtifactExitTest,ProjectionServiceTest,ReadModelStoreTest,ToolResultResolverTest,IncrementalDisplayTest,AguiQueuedRunTest`。向参数、进度、错误、旧分块写入唯一模拟源码标记；所有 HTTP/SSE 出口和新生成展示版本找不到标记，raw及未终结样本的checkpoint仍可恢复原参数和调用配对；已结束调用允许按现有逻辑compact。旧rm_block残留须不可被旧映射/版本访问，物理清理沿既有策略，不将其宣称为已删除。覆盖正在累积、终结成功/失败、审批混合、从中途游标恢复、旧版本直接详情读取、服务重启。重建前后比较内部事实，确认未被摘要替换；旧游标明确过期重取，不泄露旧块。

**失败/回退**：任何出口泄露阻断 HTML generation、Gate 2；保留 Markdown/OpenUI。不能仅隐藏前端工具详情代替修复。上线后不得回退到会把已有 HTML 参数重新外发的旧后端；优先前滚修复，必要时关相关兼容出口后评估回退。

### T4 — SDK 预算、累积与真正取消

**目标/依赖**：F 的最早资源边界；依赖 T1，在 T5 真实模型接通前证明。

**文件范围**：新增 `JT/session/HtmlArtifactBudgetTest.java`、`verification/generative-ui-v1/implementation/sdk-budget.md`；生产控制集中在拟新增 `J/config/chat/HtmlUiTurnMiddleware.java::onModelCall`，如需要靠近底层 Model.stream 才能及时限制，仅在 `ChatConfiguration` 当前模型装配点增加局部受控适配，不修改第三方 SDK。T5 后续接管该 middleware 文件。

**步骤**：

1. 复核本机锁定 sources.jar：GenerateOptions.maxTokens/maxCompletionTokens、ToolCallsAccumulator、SessionModels.stream、SessionRecorder.prepareModel/append；保存实际符号与版本证据。先用持续流式测试模型，验证哪一个现有订阅点可取消上游，而非仅让浏览器断开 SSE。
2. HTML 轮次输出 token 初始候选16384，按真实模型支持的字段传递；不能同时盲传不兼容选项。累计参数初始阈值320KiB，按 UTF-8 接收增量计数，包含 JSON 转义；处理多调用 interleave、未知名称片段与 chunk 超大。未辨认身份之前同样有轮次总预算，不能等工具调用完成才检查。
3. 达阈值停止订阅和上游请求、收口 Run 为真实取消/失败，不保存半成品、不伪造工具成功；保留已提交事实与可恢复状态。当前 HitlService/SessionRecovery.cancelPending 是等待审批取消，不可挪用为生成硬中断。
4. 记录触发时、取消到达时、最后 chunk、日志最终 bytes、内存峰值与是否仍增长；SessionModels 先记日志后传播可能有超调，必须量化。大 chunk/提供方忽略预算也需测试。无法可靠终止则不开放 HTML generation，提交最小接缝修复，不用 maxLength 冒充防护。
5. 取消异常和过大错误只记录字节/状态。已保存但未引用的产物保持不可变、继续计配额。T10 负责总磁盘成本，不把本任务当完整存储治理。

**验证/验收**：C1 `HtmlArtifactBudgetTest`；T11 使用真实目标模型复测请求参数和取消。通过标准：可观察上游停止、Run 收口、最终增长停止、无成功半文件；报告具体超调及允许预算，不能只写“测试通过”。未测真实提供方时只记 SDK/替身验证通过。

**失败/回退**：保留生成关闭；其他模块继续。不可用无限缓冲、提高限额或跳过断言解决失败。

### T5 — 工具、精简 Prompt 与上下文闭环

**目标/依赖**：A/B/C 后端最小闭环；依赖 T2/T3/T4。

**文件范围**：新增 `J/tools/HtmlArtifactTool.java`、`R/htmlui/html-ui-v1.txt`；完成 `J/config/chat/HtmlUiTurnMiddleware.java`；修改 `ChatSessions` 构造器/submit/metadata 接缝、`OpenUiTurnMiddleware` 限制措辞；新增 `JT/session/HtmlUiTurnTest.java`、`JT/tools/HtmlArtifactToolTest.java`、`JT/session/HtmlArtifactContextTest.java`。

**步骤**：

1. 工具保留名冲突检查后注册到已有 Toolkit；`readOnly=false`，三字段 schema 严格、additionalProperties=false，执行时再次校验服务端长度/类型。identity/run/call 来自 RuntimeContext 和真实执行事实，不接受模型提交 owner/session/path。
2. 权限检查与 callAsync 都默认拒绝缺失/失配上下文；仅允许本用户已登记未隐藏会话和本轮 HTML 能力，不增加业务 HITL，但保留其他 MCP 的原审批。返回设计 §6.1 的 saved 小收据或 unavailable 原因，不回显原文/堆栈。
3. onAgent 构造轮次私有状态；onSystemPrompt 使用设计 §5 的短 Prompt；onModelCall 过滤工具、施加 T4 预算。失败降级 Markdown，不增加规范工具、专门 UI Agent 或无限重试。
4. OpenUI 的全局“仅Markdown”改为“本轮不使用OpenUI，其他平台能力按各自规则”；包括目录失败路径。保留目录 r1–r4、表单、ToolResult 和权限行为。
5. onModelCall **始终处理历史 Artifact 敏感参数，即使当前轮次 HTML 关闭**：只压缩有可信终结结果的成功或失败调用；同时覆盖 ToolUseBlock.input/html 与 content 中 JSON 表达，保留 call id/name 和真实结果配对。失败不伪装 saved；未完成恢复所需参数不删除；不修改原 Msg/SessionLog。混合业务块原样保留，同轮下一次模型调用、下轮、重启后均生效。

**验证/验收**：C1 `HtmlUiTurnTest,HtmlArtifactToolTest,HtmlArtifactContextTest,OpenUiTurnTest,OpenUiCatalogRecoveryTest,ChatSessionsSkillWiringTest,McpToolMountTest`；脚本模型经过真正 submit→Harness→工具→文件→回答，断言一次保存、收据引用匹配，下一次请求不含源码标记，内部日志仍可恢复。无通用文件/Shell 工具暴露，双用户并发不串状态。

**失败/回退**：工具失败给明确文字降级；能力关闭不影响旧日志恢复和业务审批。不执行模型伪造引用；保持 T3 出口保护，即使移除工具也不能移除历史过滤。

### T6 — 严格 Directive、完成态与混合展示

**目标/依赖**：D 的真实消息入口；依赖 T1，读取契约与 T2 对齐，可先用替身开发。

**文件范围**：新增 `F/components/htmlui/artifactDirective.ts`、`HtmlArtifact.tsx`、`artifactReads.ts`；修改 `F/components/WindowedTranscript.tsx`、`openui/OpenUIReply.tsx`、`openui/answerDisplay.ts`；新增 `frontend/tests/htmlArtifactDirective.test.ts`、`htmlArtifactDisplay.test.ts`、`tests/e2e/html-artifact.spec.ts`。

**步骤**：

1. 单一 Markdown AST 内只识别独立顶层纯文本段落 `::html-artifact{id="<32位小写hex>"}`；仅双引号、唯一 id 字段。拒绝附加属性、路径、URL、大写 ID、嵌套、列表、引用、围栏和行内代码；非法语法按文字保留。借鉴 Hermes 有界解析，不搬注册中心、不切碎 Markdown 导致 OpenUI offset 失效。
2. 修改 WindowedTranscript 的入口条件，使 HTML-only 和混合回复均到同一个 renderer；OpenUI 自己保留原资格，HTML 单独要求 original/full/completed/正式最终回答。process、user、streaming、incomplete、preview、variant 均不请求正文、不执行；全量正文加载后重新判断。
3. placeholder→loading→ready/unavailable；加载前核验 HTML render 能力和准入。按 user/session/artifact 去重并取消迟到响应，版本切换、退出、hide、能力撤销清内存/卸载；API 失败手动重读，不重跑模型。
4. 每回答最多4件、页面同时最多2个可见预览，与现有窗口化展示协作；未通过准入只显示摘要/占位。普通原生 HTML 仍 skipHtml。

**验证/验收**：C2 两个新增测试，C3 `html-artifact.spec.ts`。测试真实 WindowedTranscript 入口，包括 HTML-only、OpenUI关闭但HTML实验能力有效、混合、长正文、版本切换、流式到完成、取消、晚到响应。用网络断言禁止态读取次数为0，不能只断言没有 iframe。

**失败/回退**：组件失败仅影响当前产物，保留文字；回退 renderer 时所有引用可读，不抛整页错误。能力不存在时不从 OpenUI uiVersion 推断 HTML 支持。

### T7 — 双层 Preview、主题、尺寸与本地 JS

**目标/依赖**：D/F 的轻量运行时；依赖 T2/T6。

**文件范围**：新增 `F/components/htmlui/previewRuntime.ts`、`HtmlPreview.tsx`；新增受控静态 `R/htmlui/preview.html` 与 `J/web/chat/HtmlPreviewController.java`（返回固定壳与独立响应头），在 T6 组件接入。必要时仅调整 `J/config/security/SecurityConfiguration.java` 该固定壳路由，不改整个聊天页 CSP；新增 `frontend/tests/htmlPreview.test.ts`、`tests/e2e/html-preview.spec.ts`、`JT/web/chat/HtmlPreviewControllerTest.java`。新增 `frontend/playwright.htmlui.config.ts`，修改测试专用 `JT/readmodel/ReadModelTestServer.java` 及必要的 `frontend/scripts/start-test-backend.mjs`，提供独立 HTTPS 测试入口；T11 在其后补真实产品样本，不并发修改此装配。

**步骤**：

1. 借鉴详细设计 §3 固定 Hermes 文件的主题/尺寸小函数，复制时保留 MIT 许可，不复制文件 bridge、插件系统和隐藏回合。外壳是受控固定文档，模型正文只进入内层 srcdoc，绝不进入宿主 innerHTML 或可导航同源 HTML API。
2. 双层 `sandbox="allow-scripts"`，不授 same-origin/forms/popups/top-navigation/downloads；no-referrer 和设计要求的 Permissions 限制。固定壳 HTTP CSP 与内层安全前缀按设计 §8.1，严格限制资源/worker/frame/navigation；不要通过聊天页 unsafe-inline 放宽全站。外壳响应 `Connection-Allowlist: (); webrtc=block; redirects=block`，不加 response-origin/CDN 例外，不用 Report-Only 替代执行策略。
3. host→outer→inner 逐跳校验对应 window/source、实例 token、有限 type；只收 ready/size，主题只传固定 CSS 变量；无任何 fetch/navigate/tool/用户消息桥。opaque origin 下 `*` 发送只能指向已持有的特定 window，接收端不只信 event.origin 或 token。
4. 初始高280，限制120–1200、宽100%，ResizeObserver、4px 容差、100ms布局节流；主题消息更新白名单变量，不重建 srcdoc、不丢当前计算值。离屏/刷新卸载重置交互状态，界面标注“AI生成·本地交互”。
5. 生产代码必须先经 T8 认可的准入再交付正文。受控 bootstrap 未完成前只能运行模拟探测；无认可结果就保持占位。frame 关闭/超时/error 卸载和清理 listener、timer、observer，不自动刷新死循环代码。

**验证/验收**：C1 `HtmlPreviewControllerTest`、C2 `htmlPreview.test.ts`、C3 `html-preview.spec.ts`；隔离 HTTPS 受控数据验证计算器输入变化、不调用模型/MCP，SVG/主题/宽高、错误/关闭与多帧预算；安全矩阵见 T8/T12。死循环/内存压力不得以“关闭浏览器”冒充组件恢复；记录主界面受影响程度，不能宣称 iframe 有硬 CPU 配额。

**失败/回退**：render 关闭时卸载并拒绝新正文读取；无可靠资源隔离或目标环境安全证据时保持 HTML 关闭，Markdown/OpenUI不变。

### T8 — Reporting-Endpoints 准入专项（有限验证，独立提交）

**目标/依赖**：E；基线即可开始，接入正式运行时需 T1/T7。目标是判断候选能否支持可靠准入，不是保证它一定成功。

**文件范围**：新增 `verification/generative-ui-v1/implementation/admission-probe.mjs`、`admission-report.md`、按运行时间独立保存的 results；复用现有 probe 的 HTTPS、STUN 和接收端方法，不覆盖历史脚本结果。仅当专项获认可后，修改 T1 的 HtmlUiPolicy/能力接缝、T7 的 HtmlPreviewController/previewRuntime；若需报告接收或准入状态路由，只在现有应用新增 `J/web/chat/HtmlUiAdmissionController.java` 与局部服务，不新增微服务。对应新增 `JT/web/chat/HtmlUiAdmissionTest.java`、`frontend/tests/htmlAdmission.test.ts`。

**本轮源码/官方依据（仅静态核对，不是候选已验证）**：

- [Chrome 官方指南](https://developer.chrome.com/docs/modern-web-guidance/guides/security/restrict-outbound-connections)给出 Reporting-Endpoints 与 `report-to`、enforce/report 区分；它并未提供不可伪造客户端证明。
- [Chromium connection_allowlist_utils.cc](https://chromium.googlesource.com/chromium/src/+/HEAD/content/browser/connection_allowlist_utils.cc) 的 QueueConnectionAllowlistReport/ConnectionAllowlistAllowsUrlAndReportIfNeeded 可追踪 feature flag、policy、reporting_source 与报告入队。
- [Chromium network_context.cc 固定修订](https://chromium.googlesource.com/chromium/src/+/925f969b44885626d960df90670845f2d7a3963e/services/network/network_context.cc) 的 QueueConnectionAllowlistReport 使用被阻断目标构造报告；应特别验证 URL 路径/查询是否仍携带模拟敏感标记，而非假定浏览器会全部脱敏。
- [规范草案](https://wicg.github.io/connection-allowlists/)作协议参照；实施时固定实际浏览器对应 Chromium revision，追踪 Reporting 服务队列/投递和相关测试，不能把 HEAD 当已测版本。

**实验步骤与判定**：

1. 固定 PC 浏览器精确版本、启动参数、可信 HTTPS/实验自签边界、response headers。受控 bootstrap 不带企业数据、不加载生成 HTML。实验响应头候选为 `Reporting-Endpoints: html-ui-probe="https://<受控接收端>/<短期挑战>"` 及 `Connection-Allowlist: (); webrtc=block; redirects=block; report-to=html-ui-probe`；占位地址只能由探针配置，不能复制进生产。
2. 记录当前用户会话、文档/outer/inner 实例、policyRevision、随机一次性挑战及期限；挑战不包含业务 ID/数据。让受控内层触发固定目标违规，观察报告、接收端网络事实和 bootstrap 启动标记。先核对是否被CSP/sandbox提前拦截而根本未到Connection-Allowlist；探测须选可归因于该策略的受控动作，不把CSP报告当连接策略证明，不放宽最终执行文档的限制来取得报告。要证明报告来自正在执行的 **enforce** 策略及与最终执行 frame 的继承关系；外壳报告不能自动证明另一新 frame 或重载后仍受约束。
3. 最小对照矩阵：正常强制策略、无头、Report-Only、禁用 ConnectionAllowlists、未支持浏览器、报告丢弃/延迟/重复/乱序、离线、页面刷新/导航、并发两个预览、跨用户/会话、挑战过期。Report-Only、特性关闭、无法确认者必须拒绝。不以 fetch TypeError、UA 或响应头回显判成功。
4. 主动用普通 HTTP 客户端/页面构造相同 JSON、content-type 与挑战，重放旧报告、把 A 的报告用于 B、复制客户端 supported 声明。明确浏览器内部 reporting_source 是否真的能在服务端被可信验证；HTTPS 仅保护传输、随机挑战仅关联请求，均不自动证明原生报告来源。不得把 CORS/请求头/User-Agent 作为不可伪造证明。
5. 测报告延迟分布、丢失率和实际用户等待成本；探针先固定30秒观察窗口、正常组重复10次，记录每次原始时序。30秒是实验边界，不是未经验证的生产 SLA。超时/无报告/异常始终拒绝，迟到报告不得复活已撤销实例。实例销毁、用户切换、policyRevision 变更均失效。
6. **报告外泄通道单独否决**：仅模拟标记放入 blocked URL 的 path/query、HTML、错误和报告字段，验证是否发往收集器/代理日志/备份。接收端为受控第一方，不转发第三方，限体积/速率，白名单化且不记录原始未知字段。必须分析生成 HTML 执行后是否仍可诱导原生报告带出数据；不能只靠服务端收到后删除来声称没有外传。若探测报告配置不能与执行文档安全分离、或换文档会使证明失效，记录此矛盾，不放宽策略解决。
7. 形成“可认可/不可认可/证据不足”的报告：威胁模型、源码路径和固定 revision、实际投递字段、正负对照、伪造/重放结论、实例生命周期、企业数据通道、默认拒绝与 UX 成本。成功路径须专项审批认可后才能接入；未认可时正式策略继续全拒绝。

**命令/验收**：新增脚本后仓库根运行 `node verification/generative-ui-v1/implementation/admission-probe.mjs`；仅本地/受控模拟目标，不执行企业 HTML。接入阶段运行 C1 `HtmlUiAdmissionTest`、C2 `htmlAdmission.test.ts`、C3准入场景。报告存在不是通过标准；只有上述来源/关联/继承/无新增外泄通道与失败关闭都有可复核证据，才提交“建议认可”。

**停止与回退**：最多一轮矩阵及一轮针对明确实现错误的复测；出现可伪造、无法绑定实际执行实例、不可避免的数据报告通道即结束候选探索，不无限换探针。交付证据和最小待批替代方向：继续仅实验可用、生产关闭；或另审受控 PC 准入/已正式可用的原生嵌入强制机制。此处不默认实现任何替代方案，不重做整体架构，不阻塞独立开发。T8 任务可以“实验完成但候选失败”，Gate 3 仍阻断。

### T9 — 重写、分享、复制与历史恢复边界

**目标/依赖**：C/D 的兼容收口；依赖 T3/T5/T6。

**文件范围**：修改 `J/service/chat/impl/AnswerActionServiceImpl.java::regenerate/rewrite`、`ChatShareServiceImpl.java::publish/html/renderSharedMessage`、`OpenUiMarkdown.java`、`ChatSessions.shareSnapshot`；修改 `F/components/openui/markdown.ts::readableMarkdown`、`F/components/chat/AnswerActions.tsx`（必要调用适配）、`WindowedTranscript` 降级分支。新增 `JT/session/HtmlArtifactBoundaryTest.java`；扩展 `ChatShareTest/SharedPageSecurityTest`、`frontend/tests/htmlArtifactDisplay.test.ts` 和 `tests/e2e/html-artifact.spec.ts`。

**步骤**：

1. 独立重写从真实历史构造资料前清 Artifact 正文/参数和 Directive，只保留可读摘要；toolChoice=None 继续，输出再去 Directive，不允许模型生成可执行引用。不要以当前实现“不主动拼 ToolUseBlock”推断所有文本副本已安全；扫描 content/错误和结果路径。
2. 新分享在冻结快照时替换引用为“[可视化：仅在原会话查看]”；旧快照公开渲染兜底同样过滤，不附源码、artifactId、读取 URL 或 token；shareKey 不能访问 Artifact API。复制沿现有 readableMarkdown 入口使用相同文字语义，普通围栏示例不执行。
3. variant/H5/关闭能力仅文字；历史原文保留引用以便在获准客户端读取。刷新、重启、分页、全量长正文、SSE重连、切换会话只重新读产物，不重新保存工具；损坏文件、已隐藏会话、撤销能力降级。

**验证/验收**：C1 `HtmlArtifactBoundaryTest,ChatShareTest,SharedPageSecurityTest,SessionReadIsolationTest`；C2 `htmlArtifactDisplay.test.ts`；C3 `html-artifact.spec.ts chat-share.spec.ts user-message-actions.spec.ts`。捕获 rewrite 请求/输出、公开 HTML、剪贴板、网络请求；无源码/活动引用或授权 URL 泄露，原文和调用历史不被改写，恢复后 artifactId/hash 一致。

**失败/回退**：暂停 HTML 生成及相关出口，保持原始事实；不删历史回答或修改原业务回执，不把失败重写覆盖原文。

### T10 — 存储成本、浏览器资源与故障治理

**目标/依赖**：F 的实测收口；依赖 T2–T7/T9。

**文件范围**：新增 `verification/generative-ui-v1/implementation/resource-cost.md`、`storage-cost.sql`（仅隔离库只读统计）；扩展 T2/T4 的测试及 `html-preview.spec.ts`；必要修改仅回到对应责任文件，配置说明更新 README。不新增监控平台、调度 GC 或迁移表。

**步骤**：

1. 用小样本、近256KiB合法工具样本、超过保存/流式预算样本，分别测 Artifact 文件、SessionLog/SQLite（含 WAL）、rm_raw、rm_head.checkpoint/control、rm_item/rm_block、数据库日志和备份前后实际字节。标题/摘要/JSON 转义/流式更新写放大计入；256KiB可用受控工具样本，不要求真实模型突破 token 限额生成同等大小。
2. 统计同轮后续、下一轮与 rewrite 的输入 token/请求字节，唯一源码标记应消失；内部副本允许存在。工作区、数据库与备份均按敏感数据处理；只有 Artifact 读取 API 是用户正文授权出口。
3. T1 的进程互斥为 V1 默认观测策略，测试本地内存 exporter/接收端、应用日志、HTTP错误路径没有意外源码导出。覆盖首轮输出、参数流、工具调用、结果、错误和重写；本任务不默认解除互斥。常规审计仅状态、ID、字节、hash、耗时等必要元数据，摘要也不能无审查向第三方导出。
4. 记录死循环、内存压力、连续尺寸消息、重复挂载/卸载、2个可见frame情况下宿主响应/内存与恢复；组件预算不是硬 CPU 隔离。严重拖垮聊天则限制或关闭 HTML，提出实测控制，不新建复杂执行平台。
5. 根据实测下调初始预算并更新配置/测试，不扩大架构。提交数据保留决定所需的最小清单：SessionLog/Artifact/ReadModel/备份各期限、删除责任、恢复一致性；期限由产品/运维确认，未确认禁止自动清理且 Gate 3 不通过。

**验证/验收**：C1 对应预算/存储/互斥测试、C3资源场景；SQL 统计在已证明隔离的 MySQL 上执行并记录数据库标识（不含凭据）。每个成本值有前后量、样本大小、版本和测量边界；未测 binlog/备份不得写完整成本已确认。故障有受控失败、无半文件和无限增长，主聊天不被不可恢复地拖垮。

**失败/回退**：开关关闭，保留数据，不自动删除或放宽资源限制。预算/备份或隔离未达标阻断 Gate 2；保留期限未确认阻断 Gate 3。

### T11 — 最小充分产品闭环与兼容验收（Gate 2）

**目标/依赖**：G；依赖 T5/T7/T9/T10。T8 默认拒绝必须已测试，但生产准入获批不是独立研发前置。

**文件范围**：新增 `verification/generative-ui-v1/implementation/functional-acceptance.md`、受控样本与脱敏证据；复用/扩展 `JT/readmodel/ReadModelTestServer.java` 测试装配和上述 e2e。真实模型验收使用独立工作区与隔离身份/数据库，不能直接运行含真实业务连接的 application-local 配置。

**最小矩阵与可检查标准**：

| 样本 | 必须观察到的结果 |
| --- | --- |
| 普通知识问答、明确纯文字各1次 | Markdown正常，无不必要 Artifact 调用 |
| 给定模拟数据趋势、流程解释各1次；趋势再重复1次 | 模型自主选择 HTML 可视化；实际工具调用/收据/最终引用匹配，不提供固定 HTML、不强制 toolChoice |
| 参数计算器2次 | 真实模型生成并保存；调整输入结果正确；交互后模型/MCP调用计数不增长 |
| Markdown/OpenUI/HTML混合 | 同一正式回答正确混排；OpenUI表单、来源校验、HITL不受HTML消息影响 |
| 主题、宽度、尺寸及离屏 | 主题不重置计算值，尺寸有界；离屏/刷新重置有明确说明 |
| 恢复/长正文/重连/版本 | 重启后同一ID/hash；部分正文、过程/变体不执行；不再次保存 |
| 权限/分享/重写 | A/B用户、同用户不同会话、hidden、退出缓存均隔离；公开页/复制/重写仅文字 |
| 生成失败/渲染失败 | 超额、取消、磁盘失败、404、损坏、安全拒绝仅降级当前可视化，无伪成功 |
| OpenUI/MCP/HITL | r1–r4历史、目录按需、ToolResult真实来源；审批批准/拒绝/等待取消、刷新和重复请求保持原契约；MCP用受控替身，不预约真实会议 |
| 能力/灰度/回退 | 新旧前后端组合、H5、未知客户端、关generation/关render、撤销用户资格均符合契约 |
| 安全拒绝 | 特性关闭/不支持/超时/伪造报告/策略丢失不执行；生产集合未获批则始终为空 |

**步骤/命令**：先 C1/C2/C3 自动回归，再在经人工安全复核的隔离实验环境做上述真实模型样本。保留模型精确版本、采样/预算、匿名需求、调用时间线、工具收据、源码 hash、完成态、网络计数、授权读、截图与失败样本。截图只辅证；脚本固定 HTML 只能证明 renderer，不代替真实模型闭环。完整安全矩阵仍归 T12。

**验收/回退**：所有功能、SDK资源、观测、数据保护、兼容回归项有通过证据才可申请 Gate 2。真实模型/隔离环境缺失则标未完成；不能用替身结论替代。Gate 2 即使通过，若 T8 未获认可仍保持生产 generation/render=false。

### T12 — 目标环境安全、灰度与回退审批（Gate 3）

**目标/依赖**：E/G；依赖 T8 专项认可、T11、保留策略确认。该任务的实际部署、共享资源写入和生产开启须另获授权。

**文件范围**：新增 `verification/generative-ui-v1/implementation/production-gate.md`；按已确认部署方式补 README 的配置/代理头/回退操作说明，不预建新基础设施。

**步骤**：

1. 记录获准浏览器精确版本、可信 HTTPS 域名/证书、代理/CDN响应头、壳和内层策略继承、无 service worker/缓存绕过。实验自签忽略证书错误的结果不能替代目标环境验收。
2. 在受控目标检查 DOM/Cookie/storage、fetch/beacon/WebSocket/EventSource、远程脚本/样式/字体/图片/CSS url、form、meta refresh、location/replace、链接/ping、nested frame、popup/top导航、WebRTC/STUN、恶意postMessage、worker和资源压力。每项均有内层启动证据与外部接收端正负对照；未启动不算成功阻断。
3. 准入探测先于 HTML generation 和不可信执行，报告链路无企业数据通道；不支持、特性禁用、超时、撤销、刷新后失效均降级。复核服务端不能被伪造能力声明绕过；如果专项威胁模型不满足此要求，返回 T8 审批，不降级为版本白名单。
4. 授权后先后端兼容发布（默认全关）再前端；获准测试用户小范围 PC 灰度，H5仍关。配置修改按现有重启机制，不承诺热更新。先在非生产演练：关 generation 停新生成、允许已获准历史渲染；关 render 拒绝正文读取、前端能力刷新/推送既有事件后卸载。记录撤销的最大可观察延迟和已交付内容不能追回的边界。
5. 演练部署中断、代理漏头、前后端版本不匹配、工作区备份恢复、回退到保留T3过滤的安全版本。不得仅关生成就回退到会泄露历史参数的旧版本；不删Artifact、不重跑业务工具。确认日志、数据库、产物、备份保留期限及责任。

**验证/验收**：按 T8 脚本、C3相关场景及目标环境网络检查复验，逐项记录通过/未测/失败。最终审批明确 Gate 3 通过和允许的用户/浏览器/环境范围后，才执行获授权的生产开启；不能用 Gate 2 自动替代。

**失败/回退**：任一安全/权限/准入/保留/回退项失败维持全关；关闭 render 并清活动 frame，保留 Markdown/OpenUI。未批准不自行部署，也不执行真实会议业务操作。

## 5. 验证命令与证据口径

以下是后续实施命令；新增测试文件须先由相应任务创建。使用已有锁定工具链，不自动升级。当前计划任务未运行这些业务测试。

### C1：Java 针对性测试与最终构建

在 `ag-ui/` 执行（把 TestA,TestB 替换为各任务列出的真实类）：

```powershell
mvn -B -ntp '-Dtest=TestA,TestB' test
```

T11 汇总时运行 `mvn -B -ntp test` 和 `mvn -B -ntp package`（不 skipTests）。先读涉及集成测试的资源配置；依赖真实 MySQL 的测试必须使用已确认隔离库并单列结果。构建/测试产物被占用时按项目支持方式使用独立输出，不覆盖运行制品。

### C2：前端针对性与构建

在 `frontend/` 执行，示例以 T6 为准：

```powershell
node --import ./tests/resolve-ts.mjs --experimental-strip-types --test tests/htmlArtifactDirective.test.ts tests/htmlArtifactDisplay.test.ts
npm test
npm run build
```

单任务可只运行对应文件；最后汇总执行全部单测与构建。build 的 prebuild 会检查 OpenUI 生成文件同步；若修改生成来源则按现有 `npm run openui:prompt` 生成，不能直接改生成产物逃避检查。

### C3：浏览器集成与安全探针

先在 `ag-ui/` 按 README 准备：

```powershell
mvn -B -ntp test-compile dependency:build-classpath '-Dmdep.outputFile=target/test-classpath.txt' -DincludeScope=test
```

再在 `frontend/` 运行新增/现有实际文件，例如：

```powershell
npm run test:e2e -- tests/e2e/html-artifact.spec.ts tests/e2e/html-preview.spec.ts
npm run test:e2e -- tests/e2e/readmodel.spec.ts tests/e2e/chat-share.spec.ts tests/e2e/user-message-actions.spec.ts
```

现有 `playwright.config.ts` 会启动脚本模型 ReadModelTestServer（H2/临时日志）和 Vite，且 `reuseExistingServer:true`；先核对15173/18087的服务归属，未知服务不得复用。以上默认HTTP命令只用于消息/展示集成；T7创建 `playwright.htmlui.config.ts` 后，运行 `npx playwright test --config=playwright.htmlui.config.ts` 验证HTTPS运行时。该配置必须使用独立端口、`reuseExistingServer:false`、临时证书/数据目录，启动脚本与实际端口写入同次提交的说明；不把自签实验配置当目标环境可信HTTPS验收。审批/OpenUI场景按现有 `playwright.approval.config.ts`、`playwright.openui.config.ts`、`playwright.openui-catalog.config.ts` 的 testMatch/服务设置分别运行 `npx playwright test --config=<对应文件>`；既有未提交测试改动需与所有者协调，不能覆盖。

安全专项根目录运行 T8 新脚本。原 `probe.mjs`/`resource-probe.mjs` 会覆盖历史结果；如需复用，先在新任务目录输出独立证据，不直接覆盖3403ee8的证据。测试浏览器不得关闭JS/WebRTC等能力来冒充网络策略生效；禁用特性只能作为必须失败的对照。

### 证据最小模板

每个任务记录：基线/实现commit、目标与命令、环境/模型/浏览器版本、输入样本、期望/实际、通过项、失败/未测项、恢复/清理范围。网络证据包含接收端数据和启动标记；成本证据包含测前测后；泄露测试用唯一模拟标记。不提交账号、凭据、真实企业正文、完整敏感日志或完整 tracing。

## 6. 三个门禁与审批交接

| 门禁 | 当前状态 | 通过依据与审批材料 | 不代表什么 |
| --- | --- | --- | --- |
| Gate 1 实施准入 | 已获架构审批，本计划待工程审批 | 本轮授权、3403ee8详细设计、计划任务和依赖可执行 | 不代表已经实现或可生产开HTML |
| Gate 2 功能验收 | 未通过 | T1–T7/T9–T11实现提交；真实模型→Tool→持久化→渲染→本地交互；预算/取消/成本/观测/保护/兼容回归有证据；准入失败关闭已验证 | 不自动批准客户端准入，不自动准许生产部署 |
| Gate 3 生产启用 | 未通过，HTML默认关闭 | T8专项认可；T12目标浏览器/可信HTTPS/策略矩阵、降级、企业数据保护、隔离、保留策略、灰度回退、最终上线审批 | 架构或功能通过不能替代任何此列门槛 |

审批者按任务验收标准核查源码与原始证据，不只看总结“已完成”。最终交接列出任务→commit→测试证据→门禁映射；T8 候选失败可形成已完成实验交付，但须把 Gate 3 清楚标为阻断。Gate 2 未通过也不能称产品功能已经交付。

## 7. 风险、未决项与回退原则

| 风险/未决 | 所属任务/门禁 | 处理边界 |
| --- | --- | --- |
| Reporting报告可能可伪造、延迟、错误关联或自成外泄渠道 | T8 / Gate 3 | 有限验证后专项审批，失败默认拒绝；不扩大无限技术选型 |
| SDK取消接缝和提供方预算并未动态证明 | T4/T11 / Gate 2 | 先替身再真实提供方测量，失败不启用生成 |
| 旧readmodel失效会删除raw/head | T3 / Gate 2 | 局部展示失效/重建，保留恢复事实；禁止为零重复存储重构 |
| 模型把源码错误输出到普通回答 | T5/T11 / Gate 2 | 验收Prompt与真实输出；skipHtml禁止直接执行，记录失败并降级，不宣称Prompt保证不泄露任何文本；敏感日志仍受授权/保留控制 |
| iframe无硬CPU/内存限额 | T7/T10 / Gate 2及目标环境 | 实测预算/卸载/故障影响，不能靠sandbox宣称资源绝对隔离 |
| 单实例目录扫描/配额与日志放大 | T2/T10 / Gate 2 | 实测并下调预算，不引入分布式存储或锁；不声称MySQL意味着可横向扩容 |
| 物理保留周期未确认 | T10/T12 / Gate 3 | 不自动删历史，确认工作区/数据库/备份一致策略与责任 |
| 开关撤销不是追回已交付内容 | T1/T12 | 服务端新读立即受控，前端刷新卸载延迟实测；现有配置需重启 |
| 原工作区有他人改动 | 所有任务 | 定向暂存自己的文件，隔离验证；不reset/stash/覆盖 |

回退优先级：关闭generation → 必要时关闭render并卸载 → 保留安全出口过滤的代码版本修复/回退。任何回退保留不可变产物与执行事实，不重跑MCP、不删除文件凑配额。生产包中不得残留测试绕过；HTML关闭不应关闭普通Markdown/OpenUI聊天。

## 8. 已批准设计符合性与独立自审

| 已批准决定 | 计划落实 |
| --- | --- |
| HTML核心探索、OpenUI继续保留 | T5/T6/T11，自主模型选择、不强制改全部回答 |
| Hermes精简Prompt与双层Preview | T5采用§5短Prompt，T6/T7借鉴局部函数而非移植框架 |
| Harness/Middleware/Toolkit复用 | T1/T4/T5沿真实装配，预算接缝不另造执行系统 |
| 专用Tool、无通用文件/Shell | T2/T5，RuntimeContext身份和保留名检查 |
| 不可变Artifact单文件工作区 | T2，不建正文表、不另建存储微服务 |
| S2保留SessionLog及必要内部副本 | T3/T5/T9，展示出口摘要、后续请求压缩、独立重写治理 |
| Sandbox+CSP+Connection-Allowlist | T7/T8/T12，准入先于代码执行，失败关闭 |
| PC内嵌与JS本地交互 | T6/T7/T11，H5降级、无业务桥/独立面板 |
| 不预建V2/V3、不加复杂基础设施 | 所有任务限定当前责任文件；无插件中心/评测平台/通用认证层 |
| 安全未闭合不阻塞独立研发 | §3并行顺序和实验环境边界；Gate 2/Gate 3严格区分 |

**独立自审方式**：编写完成后另起一遍审阅，以审批基线、源码接缝、任务依赖和验收矩阵逐项对照；是作者独立于编写阶段的自审，不冒称外部Agent或ChatGPT审批。本轮只检查文档和源码，未执行业务构建、模型、数据库或浏览器验收。

自审关注及已纳入的修正：

- 不沿用旧S1阶段限制阻断所有开发；生产默认全关没有改变。
- 补齐 HTML-only 的 WindowedTranscript 入口与前后端提交字段，避免只交付孤立组件。
- 明确 SessionAccess 允许新会话、hide不物理删除，读取必须单独验证现有归属和hidden。
- 指出 ReadModel.invalidate 删除raw/head的真实行为；计划要求局部展示重建而非误称原样保留。
- 覆盖 HITL decorate 后重新污染、旧contentVersion/游标、旧SSE和AG-UI出口；不只保护默认v2。
- 历史参数压缩在当前HTML关闭的轮次也生效；失败调用与独立rewrite均覆盖。
- 资源预算先于工具接入；maxLength不等于生成预算，等待审批取消不等于Run取消。
- Reporting成功报告不等于不可伪造证明；企业数据报告通道和实例更换均有否决标准。
- 测试替身、实验安全复核、真实模型功能验收、目标生产安全验收分开；无生产准入绕过开关。
- 每项任务均有前置、实际文件/符号、增改范围、步骤、命令引用、可检查标准和失败/回退；并行核心文件由单一任务顺序集成。

自审结论：可以据此从T1及独立探针开始后续实施；尚未解决的客户端准入、SDK动态预算与物理保留期限已分别进入明确任务和对应门禁，没有伪装为已验证事实。本轮交付只改变本实施计划文件。
