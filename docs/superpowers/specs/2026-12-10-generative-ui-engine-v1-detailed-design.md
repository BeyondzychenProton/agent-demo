# 智慧大脑 Generative UI Engine V1.0 详细设计

日期：2026-12-10；专项修订：2026-12-11。状态：基准 f26e968 第二轮有条件通过，S2正式通过；本轮仅最终安全验证与设计修订，等待最终审批，未进入业务实施。本文不是实施计划，也不代表已满足上线条件。

## 1. 目标、约束与事实基线

将 HTML UI 作为平台信息表达能力，以现有 Agent 自主生成、受控工具保存、回答引用、会话内嵌展示构成闭环。支持 Markdown、OpenUI、HTML 混合，图表、流程图、看板和本地计算交互。保留 OpenUI 的既有业务表单与审批行为，不永久划分两种技术的业务归属。

不建设独立面板、业务事件桥接、UI Agent、版本管理平台、额外模型决策链、微服务或通用文件工具。本文所有新增类、接口、字段、预算均为设计建议，现有事实单独标明。

上层依据：用户提供的 `D:/download/2026-12-10-smart-brain-generative-ui-engine-design.md`。当前工作树为 `cursor/Generative-UI-Engine`，HEAD `b0100ad979c30be892b052ea6bd66b2252d72f9c`，已不是概要中的 `6e0101f`。现场有 journal.sqlite3、.gitignore、ApprovalBar.tsx、两份审批 e2e 文件及 ZIP 的既有改动，本次不修改、不纳入交付。

源码核对以本地文件为准；固定链接根为 [agent-demo 基线](https://github.com/BeyondzychenProton/agent-demo/tree/b0100ad979c30be892b052ea6bd66b2252d72f9c)。根 AGENTS 的正式模块蓝图不等于本分支代码：实际入口为 `ag-ui` 和 React `frontend`，并非 backend/formal-web；本次不迁移工程结构。`rg --files` 未发现 GLOSSARY.md 或局部 AGENTS.md。README 与 `docs/superpowers/specs/2026-11-30-current-architecture.md` 用作地图，行为仍以源码为准。Notion 指南已读取，但返回 deleted 标记；不以它证明当前项目实现，也不恢复或写入该页面。

## 2. 当前源码核对与改造落点

以下后端路径相对于 `ag-ui/src/main/java/com/beyondzy/demo/`。

| 责任 | 已核对事实与符号 | 本次必要变化 |
|---|---|---|
| 运行装配 | `session/ChatSessions.java` 构造器注册 Toolkit、SkillTurnMiddleware、OpenUiTurnMiddleware；disableFilesystemTools/disableShellTool/disableWebTools 等仍生效 | 增加一个 Artifact Tool 与一个轮次 Middleware，继续关闭通用工具 |
| OpenUI Prompt | `config/chat/OpenUiTurnMiddleware.java` onAgent/onSystemPrompt/onModelCall；运行上下文固定轮次能力，模型请求副本压缩旧目录结果 | HTML 独立能力状态；修正 OpenUI 的“仅使用Markdown”全局措辞，改为“本轮不使用OpenUI；其他平台能力按各自规则” |
| 本地平台工具 | `tools/OpenUiCatalogTool.java` callAsync 从 ToolCallParam 获取 RuntimeContext，验证状态与 user/session | 借鉴注册和可信上下文，不照搬只读标志与无条件授权 |
| 事实与投影 | `readmodel/ChatItems.java` 保存 ToolUseBlock、arguments、流式生成参数；README 主链为 SessionLog→ProjectionService→ReadModelStore→rm_*→SSE | 仅对外展示边界替换 Artifact 参数为摘要；保留内部 rm_raw/checkpoint 的原参数，避免破坏恢复 |
| 消息展示 | `frontend/src/components/openui/OpenUIReply.tsx` ReactMarkdown skipHtml、code renderer、activeUiBlocks；原 OpenUI 支持流式解析 | 增量添加顶层段落 Directive 节点，不改变 code renderer 与历史目录 |
| 完成态 | `frontend/src/components/openui/answerDisplay.ts` AnswerDisplay/resultEligible/renderEligible 区分原文、变体、完整正文、流式与不完整 | HTML 比 OpenUI 更严格，只在完整、完成的正式回答激活 |
| 客户端能力 | `frontend/src/components/openui/capabilities.ts` 服务端查询、请求声明、30秒刷新、focus 刷新 | 响应增加可选 htmlUi 字段，老客户端忽略；不把 uiVersion=chat-ui-v1 当 HTML 支持 |
| 重写 | `service/chat/impl/AnswerActionServiceImpl.java` regenerate/rewrite 独立模型调用，OpenUiMarkdown.readable 处理输出 | 额外过滤 Artifact 参数与指令，重写不产生/加载 HTML，不重新运行工具 |
| 分享 | `service/chat/impl/ChatShareServiceImpl.java` renderSharedMessage 使用 commonmark escapeHtml/sanitizeUrls，去除活动 OpenUI；html 检查分享状态与隐藏会话 | 分享冻结时将 HTML 引用转换为可读占位，不附正文、授权地址或 ID；旧快照渲染时也过滤 |
| 删除 | `service/session/impl/AgentSessionServiceImpl.java` hide 是侧栏隐藏；分享以 hidden 拒绝访问 | 明确定义隐藏后 Artifact 立即不可读，不能假定已有物理删除 |
| 依赖 | `ag-ui/pom.xml` AgentScope 2.1.0-BETA1、Spring Boot 4.0.4、CommonMark 0.24.0 | 不为此升级框架；SDK 日志钩子能力未验证，不能许诺无源码落日志 |

缺失：产物存储、受控保存工具、授权读取、HTML 引用解析、运行时安全封装及验收。现有业务授权、SSE、消息版本、水位、长正文加载均复用。

## 3. Hermes 源码研究与复用边界

2026-12-10 获取 Git tree SHA `0f7467b4c97c6a146ccecc15627c06d3508ce99c`；下列核心文件通过该固定 SHA 的 raw URL 读取。Git clone 失败不影响已读取文件的源码研究；未运行 Hermes。许可证为 MIT，若复制实现须保留版权与许可；本设计优先借鉴小函数，不搬运插件系统。

| 源码（固定引用） | 机制与本项目处理 |
|---|---|
| [agent/prompt_builder.py](https://github.com/NousResearch/hermes-agent/blob/0f7467b4c97c6a146ccecc15627c06d3508ce99c/agent/prompt_builder.py) PLATFORM_HINTS desktop | 用少量文字描述实际图形客户端、生成 HTML 文件、独立行 preview 引用、主题与尺寸；还包含独立面板和隐藏用户回合能力。本项目仅保留内联、本地交互说明，文件路径换成受控 ID，删去业务回传 |
| [lib/transcript-directives.ts](https://github.com/NousResearch/hermes-agent/blob/0f7467b4c97c6a146ccecc15627c06d3508ce99c/apps/desktop/src/lib/transcript-directives.ts) segmentTranscriptDirectives、remarkTranscriptDirectives | 词边界识别、属性解析、2048 字符上限、处理 GFM 自动链接分割；不合法或未注册内容保留文字。可借鉴有界解析测试；本项目只支持一个严格独立段落语法，无注册中心 |
| [transcript-directive.tsx](https://github.com/NousResearch/hermes-agent/blob/main/apps/desktop/src/components/assistant-ui/transcript-directive.tsx) paragraphPlainText、DirectiveEntry | 本次读取 main 快照：纯文本段落识别、稳定组件身份、错误边界、传 owning session。未将该 main 文件冒充固定 SHA 校验；机制参照，不直接复制整个贡献系统 |
| [inline-preview-directive.tsx](https://github.com/NousResearch/hermes-agent/blob/0f7467b4c97c6a146ccecc15627c06d3508ce99c/apps/desktop/src/components/assistant-ui/inline-preview-directive.tsx) InlineHtmlFrame | 等 streaming=false，localPreviewTarget 解析路径，readDesktopFileText 取文本，失败退附件；sandbox=allow-scripts、srcdoc。主题收集、measurementScript、frameSizeFromMessage、withInlineChrome 可小范围改写 |
| 同文件 collectThemeBridge/themePrelude | 注入前置 CSS、透明背景、字体、颜色；主题变化重建 srcdoc。本项目改用本仓库 token，主题消息仅更新 CSS，避免重建造成计算器状态丢失 |
| 同文件 measurementScript/frameSizeFromMessage | ResizeObserver 上报高度，token 校验、有限数值、120–1200 高度、4px 容差；本项目增加 event.source 校验与消息频率预算 |
| 同文件 intentScript/evaluateIntent | 可以向 composer 发隐藏用户回合。本项目完全不引入；token 不是授权，不把任何 frame 消息转换成用户或工具操作 |
| [preview-document-frame.tsx](https://github.com/NousResearch/hermes-agent/blob/0f7467b4c97c6a146ccecc15627c06d3508ce99c/apps/desktop/src/components/ui/preview-document-frame.tsx) PreviewDocumentFrame | 原生桌面用 srcdoc；浏览器模式用独立 preview 页面及 postMessage 以获得自己的 CSP。说明不能假定 Electron 与普通 Web 的 CSP 相同 |
| [lib/desktop-fs.ts](https://github.com/NousResearch/hermes-agent/blob/0f7467b4c97c6a146ccecc15627c06d3508ce99c/apps/desktop/src/lib/desktop-fs.ts) readDesktopFileText/fsRoute | 本地 bridge 或鉴权 /api/fs/read-text 读取，可携带 session owner。本项目不开放文件 API，用 owner/session/artifact 精确读取 |

Hermes 生成机制是模型写文件，再引用已有文件，不是 Directive 内携带源码。文件工具实现及完整 Electron 安全配置未穷尽审计；不能据此声称 Hermes 已满足企业 Web 的外传防护。内联预览源码没有提供本项目要求的完整网络封锁证明。

## 4. 整体链路与责任

```mermaid
sequenceDiagram
 participant W as PC Web
 participant H as 现有 Harness
 participant T as HtmlArtifactTool
 participant S as ArtifactStore
 participant L as SessionLog/ReadModel/SSE
 W->>H: 提交需求与 html-ui-v1 能力声明
 H->>H: 服务端策略接受并注入短 Prompt
 H->>T: 模型调用 title/summary/html
 T->>S: 校验可信归属、配额、幂等后保存
 S-->>T: immutable artifactId
 T-->>H: 小收据与引用
 H->>L: 正式回答含 Markdown/OpenUI/引用
 L-->>W: 既有事件与完整消息
 W->>S: 登录态授权读取会话内产物
 S-->>W: JSON 正文及摘要
 W->>W: 完成态核对、安全能力门槛、沙箱挂载
```

只新增 HtmlArtifactTool、HtmlUiTurnMiddleware、HtmlArtifactService（含本地存储实现）、读取 Controller 和前端 HtmlArtifact/解析辅助文件。沿用 tools/config/chat/service/chat/web/chat 分层；不创建 Engine SPI、Artifact 插件平台或独立权限中心。工具只能保存本次生成内容，不得读写任意路径。

## 5. Prompt 与轮次能力

建议在已有 `/api/chat/ui-capabilities` 返回可选 `htmlUi:{version:"html-ui-v1",generationEnabled,renderEnabled,policyRevision}`。提交增加 `html_ui_version`；旧请求缺省关闭。浏览器 channel 只是兼容声明，不是授权；服务端重新计算登录用户灰度、全局开关和能力版本，写入受信轮次 metadata。续跑从已接受 metadata 恢复；新轮次未声明不继承。工具执行时重新检查总开关与会话状态。

HtmlUiTurnMiddleware 在 onAgent 建立不可串线的 RuntimeContext 状态，onSystemPrompt 添加下面全文，在 onModelCall 过滤工具可见性、压缩已完成 Artifact 调用参数副本。工具仍须自行校验，不能依赖模型看不见工具。OpenUI 与 HTML 分别开关；只修改 OpenUI 全局禁止其他表达的措辞，不改变目录加载、表单触发及权限规则。

完整注入 Prompt（仅 generationEnabled 时）：

```text
你正在使用支持内联 HTML 组件的聊天界面。当图表、可视化或本地交互更有助于用户理解时，可生成自包含的 HTML、CSS 和 JavaScript，并调用 save_html_artifact 保存。
在回答中保留简短结论，将工具返回的 ::html-artifact{id="…"} 单独成段原样引用；不要把 HTML 源码贴进回答，不要编造 ID。
组件宽度随聊天列变化，高度在 120–1200px 内自适应。使用 var(--foreground)、var(--muted-foreground)、var(--accent)、var(--border)、var(--card) 与宿主字体，背景透明、布局紧凑；图表随宽度重绘。
仅使用内联资源和浏览器本地计算，不加载外部库、图片或字体，不联网、不导航、不调用平台业务。不要编造业务数据。文字已足够或用户要求纯文字时使用 Markdown；现有 OpenUI 表单、工具权限和审批规则继续适用。
```

不增加按需 HTML 规范工具。失败工具收据要求以 Markdown 回答，不把一次失败升级为无限生成循环。Prompt 不是安全控制。

## 6. Artifact Tool 与存储契约

### 6.1 工具

名称 `save_html_artifact`，平台保留名，装配时检测 MCP 同名冲突。JSON Schema 为 object、additionalProperties=false，required=[title,summary,html]，三个字段皆 string。title 1–80 字，summary 1–500 字，html UTF-8 1–256KiB（服务端按字节再校验，JSON 字符长度不是字节限制）。只接收自包含 text/html；不支持 URL、路径、附件、更新已有 ID 或脚本执行。

成功结果：

```json
{"status":"saved","artifactId":"<32位随机小写十六进制>","title":"成本测算","summary":"调整数量查看总成本。","bytes":12345,"sha256":"<64位摘要>","reference":"::html-artifact{id=\"<32位ID>\"}"}
```

失败结果：`status=unavailable,reasonCode=disabled|invalid_input|quota_exceeded|storage_unavailable|session_unavailable|idempotency_conflict,fallback=markdown`，不返回源码、物理路径、堆栈或他人存在信息。保存成功后只返回收据；不得在失败说明中回显 html。

工具是本地写入，readOnly=false。授权为已登录且会话属于当前用户、当前轮次能力有效、会话未隐藏、配额允许；无需业务 HITL，不冒充只读工具绕过权限。沿用 ToolBase/ToolCallParam，身份由 RuntimeContext 与现有 SessionAccess 交叉核对，不接受模型 userId/sessionId。不能照搬 OpenUiCatalogTool 的无条件 allow。

### 6.2 最简持久化方案

推荐沿用当前单实例持久工作区：`chat.workspace/<服务端用户目录>/artifacts/<服务端会话键>/<artifactId>.json`。一个 JSON 文件含 schemaVersion=1、artifactId、owner、session、runId、toolCallId、title、summary、html、bytes、sha256、createdAt。归属键仅服务端生成/验证；禁止分隔符、路径穿越、符号链接逃逸；最终 real path 必须在用户根下。运行目录不被静态资源映射。

单文件封装避免元数据和正文两份文件的不一致；UTF-8 临时文件写完、flush 后同文件系统原子 rename，完成后才回成功。运行上下文不在共享 Tool 实例保存。按 user/session 的现有单实例协调模式加短锁，锁内检查数量与幂等；不新建分布式锁。

幂等键为可信 `(owner,session,runId,toolCallId)`：重试查已有文件的该键，相同 sha256 返回同一收据，不同正文拒绝冲突。每会话最多 50 件、累计 10MiB，每轮最多 4 件，每用户最多 100MiB；均为待实测预算。小规模目录扫描足够，不建数据库索引平台。用户级配额需用户级锁；单会话锁不能保证用户配额。

正文权威来源是 Artifact 文件；SessionLog 是执行事实；rm_* 既含展示投影也含内部恢复数据，后者允许保留原参数副本。MySQL 不增加独立 Artifact 正文表；内部副本不成为可修改产物或授权读取的第二事实源，不增加跨存储事务。代价是日志与产物必须一起备份，仍只承诺现有单实例工作区部署，不能因有 MySQL 就声称横向扩容可用。

保存后回答未引用、Run 中止的产物保留并计入配额；不做复杂 orphan GC。会话 hide 后立即拒绝新写和读取，已挂载 frame 在删除事件/能力刷新后卸载；不能追回浏览器已获取内容。物理数据随该会话日志的既定保留策略清理；当前未确认日志物理清理周期，因此不擅自新增自动删除任务。审批须确认保留期限；磁盘满时失败降级、不删除历史凑配额。

### 6.3 日志与 Token 成本

HTML 必须作为工具输入生成，首次模型输出 token 无法消除。当前 ChatItems 会保存 call/input/arguments，单改工具结果不能解决重复。

V1 不侵入 SDK 改写 SessionLog，也不重构 ReadModel 恢复协议。允许原始参数进入执行日志、SDK 事件及必要的内部恢复副本。**撤销原设计“不新增正文到 rm_*”与验收“rm_*不含源码”的承诺**：rm_raw.payload 与 rm_head.checkpoint 可含 HTML；原始数据仍仅供执行、投影恢复及授权服务内部使用，不是 Artifact 读取接口。

完整数据流（静态源码核对）：模型参数片段 → SDK SessionModels.stream 的 model/chunk 与 SessionRecorder 记录 → ChatItems 中 arguments/ToolUseBlock/input/content 与 drafts → ProjectionService.syncUnsafe 分成 raw、view、checkpoint 三路 → ReadModelStore.commit → ReadModelPersistenceServiceImpl.commit。raw 原样 JSON 写 rm_raw.payload；checkpoint 保存 openItems 与未闭合参数前缀，写 rm_head.checkpoint；control 保存事实与审批恢复信息，可能含带 call 参数的交互事实，不能宣称天然无源码。SessionRecorder.prepareModel 还会保存 request/prepared（messages/tools/options），状态快照和提交后的 ToolUseBlock 也可能持有参数。Artifact 成功保存后才成为不可变产物权威副本。

| 数据角色 | 实际位置与边界 |
|---|---|
| 权威产物 | 工作区 Artifact 单文件，只由工具新增，读取必须验证 owner/session/hidden |
| 执行事实 | SessionLog：model/chunk、消息/工具/状态事实、request/prepared；保留恢复所需原参数 |
| 内部恢复 | rm_raw.payload、rm_head.checkpoint，必要时 rm_head.control；不在这些位置做破坏性脱敏，不改调用配对或 draft JSON 恢复 |
| 对外展示 | ThreadViewAssembler.toolCard 当前会取 call.input 或 arguments；设计须按精确工具名生成安全摘要，覆盖 generating_arguments、成功、失败、progress/error/hitl。必须在 ReadModelStore.preview **之前**转换，否则原文进入 rm_item payload、rm_block.body（rm_content 为块映射），rm_change 续读又会取这些展示版本 |
| 后续模型上下文 | onModelCall 仅改请求副本，已终结成功/失败调用都压缩；原日志和 raw 保留。重写另走独立模型路径，须单独过滤 |

公开出口核对：ReadModelController 的 `/api/v2/threads/{id}/view`、`events`、`items/{itemId}/content`返回展示及分块；`tool-results/{toolCallId}` 经 ToolResultResolver 从 raw 找来源再组装结果，只允许 Artifact 小收据。ChatController 的 `/sessions/{id}`、`/sessions/{id}/stream`、`/threads/{id}/view`、`view/events` 以及 AguiController connect 兼容流也必须覆核。现有 SessionLog 原事件 stream 不能直接输出 Artifact 原始参数或 model/chunk；保持事件游标/状态/调用ID但替换该工具内容。不要只保护默认 v2 入口。Display/兼容快照持久层亦可能从原日志派生副本，按相同敏感数据管理，并在其对外适配处过滤。没有证据表明当前代码已做 Artifact 特定过滤（工具尚未实施）。

对旧展示版本的策略：复用现有派生格式失效/重建机制，使携带原文的旧 rm_item/rm_block 不可经历史游标读出；content 接口对 Artifact 的 arguments/progress 等字段显式拒绝原始分块（可只提供摘要），不能因重新投影当前页就放行旧版本。保持 raw/checkpoint 不变；必要的内部分块不因为前端隐藏而被当作安全。分享/复制/变体继续第7章文字降级。

成本不是固定两份：256KiB 源码除 Artifact 外，还可能在 arguments 字符串、call.input、日志参数片段/完整消息/请求快照、rm_raw、未完成 checkpoint 中出现；JSON 转义及更新写放大、数据库日志与备份还会增加体积。应测量每次运行工作区文件增量、各 rm_* 字段字节与数据库备份变化；不能直接以 Artifact 配额约束总日志磁盘。保留现有恢复副本是本轮批准方向，实测倍数仍待未来隔离 SDK/存储集成验收。MySQL、工作区、备份均按相同敏感数据等级保护，日志/数据库维护权限不得被当作 Artifact 用户读取授权。

onModelCall 对已完成且有匹配可信工具结果的 ToolUseBlock.input/html 和 content 中 JSON 参数替换成小收据；保留 call id/name、调用结果配对及其他混合业务块。不修改原 Msg/日志；未完成或失败调用不能凭猜测伪造 saved。同轮后续模型调用与下轮都压缩。历史恢复后从执行事实核对匹配。重写的独立模型路径也必须过滤，不只改 Harness。

观测/Tracing/HTTP 错误日志禁记 html 与原始参数；现有 SDK/Tracing 原始日志是否可配置脱敏是实施前需核验的具体接缝。若生产观测无法避免扩散，关闭 Artifact 生成，不能以缩短 tool result 代替修复。SDK 事件多次存储的磁盘膨胀需用 256KiB 样本测量并据实下调预算。

## 7. 读取接口与消息渲染

`GET /api/sessions/{sessionId}/html-artifacts/{artifactId}`，登录态沿用 apiFetch；服务端以 UserContext.require 验证已存在且未隐藏的 owned 会话，再匹配文件内 owner/session/id。不能仅用 assertOwnedOrNew 判定新会话可读。返回 JSON `{artifactId,title,summary,html,sha256,bytes}`，`Cache-Control: no-store`、`X-Content-Type-Options:nosniff`；不提供可直接执行的同源 HTML URL，不开放 CORS。未登录401；不存在/跨用户/跨会话/隐藏统一404；关闭503；损坏/摘要错误返回受控不可用，不输出半文件。

引用唯一语法为 `::html-artifact{id="0123456789abcdef0123456789abcdef"}`，独立顶层纯文本段落。只认双引号、精确字段、32位小写 hex；不支持路径、URL、title 属性、嵌套、列表/引用块/代码块/行内代码。标题来自已授权产物。错误语法保留普通文字，不猜测纠正。

在 OpenUIReply 的 ReactMarkdown 段落/AST 扩展识别，保留同一 Markdown 文档和现有 code renderer，避免分割字符串破坏 OpenUI offset、列表和代码围栏。普通 HTML 仍 skipHtml。用户消息、过程消息、部分文本预览、streaming/incomplete 回答只显示文字或占位；完成且 full 原始正式回答才请求产物。长正文须先加载全量；回答版本切换按 versionKey 卸载，不能误沿用原文完成态。

状态：placeholder→loading→ready 或 unavailable。每条回答最多4件、页面同时挂载最多2个可见 frame；与现有窗口化展示配合，离屏卸载会丢本地交互状态，这一 V1 限制在组件说明中表达。加载请求按 user/session/artifact 去重，切换用户/退出/会话删除清空；取消旧请求，禁止迟到响应写入新会话。失败可用户手动重试授权读取，不自动重跑模型工具。

复制：文字结论保留，引用替换“[可视化：仅在原会话查看]”，不复制源码/内部 URL。分享：在冻结 snapshot 时转换，并在公开渲染兜底过滤旧 snapshot；不扩展公开产物 API。重写只生成 Markdown，输入去掉 Artifact 调用正文与指令，输出清除指令；历史原文保留引用。V1 变体不激活 HTML，即使模型意外输出合法 ID。OpenUI 历史格式、目录 r1–r4、动作回执与审批继续原逻辑。

## 8. HTML Runtime、安全边界与阻断项

### 8.1 轻量封装方案

候选为 iframe `sandbox="allow-scripts"`，绝不授予 allow-same-origin、forms、popups、top-navigation、downloads 等权限；referrerPolicy=no-referrer、禁 camera/microphone/geolocation/clipboard/fullscreen。源码只进入 frame 的 srcdoc，不进入宿主 innerHTML。注入固定安全前缀后再放 HTML，主题值来自白名单宿主变量，不能拼入模型 CSS 属性值。原始 HTML 不得作为同源可导航页面暴露。

候选 CSP：`default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src 'none'; connect-src 'none'; media-src 'none'; object-src 'none'; frame-src 'none'; worker-src 'none'; base-uri 'none'; form-action 'none'`。不允许 eval、CDN、blob script 或远程样式；图表使用内联 SVG/canvas，字体用系统字体。策略须先于任何不可信标签生效；不能用正则替换 head 声称安全解析完成。srcdoc 继承宿主策略，meta 只能进一步收紧而不能放宽；若宿主禁止内联脚本，则采用 Hermes 所示同应用静态受控 preview 外壳承载，单独 CSP 响应头，不放宽整个聊天页面。外壳只接收对应父 window 的初始化，且仍不给业务桥。

主题前缀设置 `--foreground/--muted-foreground/--accent/--border/--card`、系统字体、transparent、margin:0、color-scheme。切换主题用带挂载 token 的有限 CSS 消息更新，不重载代码。高度初始280，范围120–1200，宽100%；ResizeObserver 上报，父端必须 `event.source===iframe.contentWindow`、匹配 type/token、有限数值，4px 容差，最多每100ms一次布局更新。只接受 ready/size，拒绝任何 navigate/fetch/send/tool 消息。token 不对 frame 内脚本保密，只用于帧实例关联，不是授权能力。

### 8.2 S1 最终验证：Connection-Allowlist 与客户端准入

历史依据：f26e968 已验证 sandbox/严格 CSP 的宿主与导航隔离，但双层壳仍可发出 WebRTC/STUN。第二轮审批认可既有架构及 S2；本节仅收敛剩余通信与准入，不要求重做整体设计。原生 iframe 仍没有应用可配置的硬 CPU/内存额度，已批准的预算、可见帧限制与异常处理要求继续有效。

**候选最终网络契约**：受控 Preview 静态外壳的 HTTP 响应头添加以下值，叠加第8.1节 CSP 与双层 `sandbox="allow-scripts"`。只作用于预览文档，不加到宿主聊天页面或 Artifact JSON API；不使用 Report-Only，也不加入 response-origin/CDN 例外。内层 HTML 通过 srcdoc 接收，继承外壳策略，继续无业务桥、无通用文件工具。

```http
Connection-Allowlist: (); webrtc=block; redirects=block
```

[Chrome发布说明](https://developer.chrome.com/blog/connection-allowlist-announcement)说明响应头从Chrome152正式支持；[规范草案](https://wicg.github.io/connection-allowlists/)定义空连接列表、默认阻断WebRTC/重定向及local-scheme文档继承policy container。它不是W3C正式标准。`postMessage`不属于该网络策略的控制范围，仍由宿主白名单、source与实例token约束。不能因此放开原CSP/worker限制。

**实际验证**：Chrome158.0.8127.108、Windows、隔离HTTPS双层壳；所有最终样本都收到内层启动标记。带候选头时STUN UDP接收0包，无头及禁用ConnectionAllowlists特性的阳性组各3包，证明限制执行到内层srcdoc而非仅外壳。HTTP loopback补测也为0包，且isSecureContext=true；不能推广为任意明文HTTP受信。HTTPS使用临时自签证书，仅在测试context忽略证书错误，未改系统信任或生产配置；生产必须使用正常可信HTTPS。计算器7→21、SVG、主题变量更新与宽度/高度上报仍可用。导航、资源、API和postMessage已有控制回归见[专项报告](../../../verification/generative-ui-v1/REPORT.md)。

重定向单独用测试专用response-origin列表允许初始请求：redirects=block时接收端只收到初始请求，allow对照收到初始与落地请求。正式候选仍为空列表，不允许这些测试端点。测试只有本地模拟数据；未声称建立完整WebRTC数据通道，也未测试所有浏览器或HTTP/3链路。

**剩余阻塞是可靠客户端准入，不能以“Chrome>=152”解除**。响应头在不支持或被禁用时会被忽略；本轮禁用特性后，即使响应仍携带同一头，STUN再次到达。普通JS只能看到fetch TypeError，无法取到DevTools的ERR_NETWORK_ACCESS_REVOKED原因。ReportingObserver探索中未收到可用的本地connection-allowlist通知（未部署Reporting-Endpoints收集器），不能把其API存在或没有通知当证明。无头与禁用对照的no-cors canary可达，有头时不可达，但拒绝也可能由网络故障等原因造成，不能仅以拒绝自动授权执行。CORS fetch还可能在请求已发出后因opaque origin返回TypeError，因此最终对照使用no-cors，不以CORS失败证明阻断。

`'connectionAllowlist' in HTMLIFrameElement.prototype`在当前正常启动Chrome158中为false；这是另一项Embedded Enforcement能力，不能用它否定基础响应头支持。[Chrome工程指导](https://developer.chrome.com/docs/modern-web-guidance/guides/security/restrict-outbound-connections)明确不建议生产依赖该实验性嵌入能力。本文不通过实验flag、UA声明、回显响应头、字符串过滤或一次请求失败绕过准入。

结论：本轮已为候选原生组合提供STUN阻断及功能兼容正向证据，**S1尚不具备整体关闭条件**。默认拒绝契约见第9节。当前最小待批方向是单独解决可靠策略生效证明（例如原生嵌入强制能力正式可用后验证其握手，或另审受控PC准入）；不扩大为新执行服务，也不重新整改S2。继续专项验证需围绕此一个缺口，不再重复Prompt、存储和整体架构调研。

参考：[MDN iframe](https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/iframe)、[CSP](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy)、[connect-src](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy/connect-src)、[sandbox](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy/sandbox)。CSP sandbox 需 HTTP header，不能把它写进 meta 后认为已生效。

### 8.3 风险与控制矩阵

| 风险 | 工程控制及证据要求 |
|---|---|
| 跨用户/会话 | 每次读取重新鉴权，owner+session 精确匹配，不凭 ID 或前端缓存授权；同用户另一会话也拒绝 |
| 伪造引用 | 语法不是授权；不存在/错归属统一404；从用户/工具过程文本不激活；有效同会话 ID 可引用已有产物，引用不扩大权限 |
| 宿主 DOM/Cookie | opaque origin、无 same-origin；不把登录凭据或业务数据通过 postMessage 注入；认证只发生在父页面取正文 |
| 业务操作 | 不存在 iframe→Agent/MCP 桥，消息白名单；现有业务 API 仍需登录、授权、审批，不能把 CORS 当鉴权 |
| 网络外传 | 候选Connection-Allowlist空列表叠加CSP与sandbox，当前Chrome内层STUN已验证阻断；可靠准入尚未成立，S1未关闭，不生产开启 |
| 恶意脚本 | 大小/数量/可见 frame 预算、可关闭组件、卸载；不声称这些是硬 CPU 限额。死循环风险纳入 S1 |
| 社会工程 | frame 边框标示“AI生成·本地交互”，不允许伪装平台审批；不承诺模型生成结论是业务回执 |
| 分享扩权 | 只分享已有文字摘要，不复制 HTML/产物 ID/访问 token，不接受 shareKey 访问 Artifact |
| 数据残留 | no-store、退出清内存、会话 hide 禁读；备份与日志遵循相同敏感数据策略 |

## 9. PC/H5、灰度与回退

推荐 V1 仅 PC Web；H5 HTML generation/render 关闭，继续 Markdown/OpenUI，历史引用显示原会话可视化提示与文字结论。PC/H5 同属 frontend，不能另建一套消息管线。能力失败默认关闭。客户端伪造 pc 不得提升数据权限。


客户端准入采用默认拒绝：服务端灰度资格只是业务资格；宿主在未取得可靠的**实际策略生效证明**前，不向外壳发送HTML、不挂载不可信执行文档，也不启用HTML generation。user-agent、uiChannel、版本字符串及客户端自报supported均不构成安全证明。任何证明缺失、超时、异常、刷新/用户切换/能力撤销均降级Markdown/OpenUI。判定发生在受控静态bootstrap中，必须先于生成代码执行；不能让不可信HTML自己报告“检查通过”。

最低版本分两层：响应头的官方功能基线是Chrome152，实际验收范围仅Windows Chrome158.0.8127.108；两者都不是当前已批准的产品准入凭证。由于本轮未建立可信运行时证明，当前默认允许执行的HTML客户端集合为空；不能宣传Chrome158已可正式启用。待审批解决准入后再固定受支持版本与必要的复测契约。H5、未知浏览器、特性被关闭或无法确认者一律降级。不以读取产品数据或试运行生成HTML来做能力探测。

新增独立 `chat.html-ui.generation-enabled=false`、`render-enabled=false`、`pc-enabled=false`、`h5-enabled=false`、`rollout-user-ids` 显式列表。S1解决、审批通过及验收后才逐项启用 PC 灰度。关闭 generation 仍可保留经批准的历史渲染；紧急关闭 render 后卸载 frame、拒绝正文读取，Markdown/OpenUI 不受影响。原有配置需重启的事实不改写成热更新承诺，部署回退以配置+重启为准；前端刷新能力用于感知服务端状态。

后端先兼容新增可选字段，再发布前端，默认关闭；旧前端保留 Directive 文字不崩溃，未完成升级不启用生成。若回退后端不认识能力，新前端关闭 HTML。无数据库迁移；备份工作区须包含 artifacts。禁止在本次设计阶段部署或执行真实业务写操作。

## 10. 最小充分验收与上线条件

2026-12-10 基准仅执行源码阅读与文档检查。2026-12-11 已执行隔离浏览器专项验证，见 [专项报告](../../../verification/generative-ui-v1/REPORT.md)；未运行真实模型、MySQL、MCP、项目构建或业务测试。下列完整产品验收仍待实施后执行。

| 验收层次 | 最小样本与通过要求 |
|---|---|
| 真实自主决策 | 固定实际模型版本与配置：普通知识问答、明确纯文字、给定数据趋势、流程解释、参数计算器各1个，核心可视化/计算器再重复一次；不给固定 HTML 或工具强制调用。记录原始需求、真实调用、收据、正式引用和截图，出现不合理选择需解释/修复后复测 |
| 本地交互 | 计算器调整参数结果正确，网络记录无模型/MCP调用；图表缩放适配，主题切换不重置当前计算值 |
| 持久恢复 | 服务重启、刷新、历史分页、完整长正文加载、SSE重连、切换会话均显示同一产物；不重新调用保存工具；文件损坏可降级 |
| 工具/存储 | 同call重复保存同ID、不同内容冲突；并发配额、超长输入、未知字段、身份缺失、磁盘满、原子写中断；不出现可读半文件 |
| 权限 | 未登录、另一个用户、同用户另一会话、隐藏会话、伪造ID、路径穿越、旧登录退出后缓存均拒绝；错误不泄露存在性 |
| 安全 | DOM/Cookie/storage访问；fetch/beacon/WebSocket/EventSource；远程script/css/font/img、CSS url、表单、meta refresh、自身location/replace、链接/ping、嵌套frame、popup/top导航、WebRTC、恶意postMessage、死循环/内存压力。用受控外部接收端验证是否收到请求，不能只看控制台报错 |
| 成本 | 256KiB样本检查 SessionLog与内部rm_raw/checkpoint实际增量、对外展示/SSE/详情不含源码、下次模型请求不含源码、rewrite不含源码、Tracing不泄露，保留工具配对 |
| 展示与退化 | 混合Markdown/OpenUI/HTML；不完整指令、围栏中的示例、过程消息、部分正文不执行；加载失败只影响当前组件；关闭开关、H5、变体、复制、公开分享均符合边界 |
| OpenUI回归 | 按需目录r4及r1–r3历史、两字段表单、ToolResult来源、审批批准/拒绝/等待取消、刷新与回答版本；保留现有针对性测试 |

上线条件：架构审批通过；S1有可验证解决方案；真实模型闭环、目标浏览器安全矩阵与回归通过；工作区备份/配额/观测脱敏就绪；PC灰度与回退演练成功。任何一项缺失不得标记 V1 完成。验收证据应记录浏览器精确版本、目标域名/CSP、模型版本、运行配置、成功与失败样本，避免用截图代替真实链路。

## 11. 关键决策状态与待审批事项

S2、Prompt、工具和存储方案已通过，以下不重新发起其设计审批；第1项为本轮剩余安全决策，第3项仅保留既有物理保留期限待决事实。

1. **S1 剩余准入阻断**：候选Connection-Allowlist组合的已测STUN阻断成立，但尚未有可靠网页运行时生效证明。审批是否仅继续准入专项验证；在此缺口解决前不进入完整业务实施计划，不以版本灰度代替安全证明。
2. **客户端范围**：本轮已确认 PC Web 专项验证，H5 保持既有能力；是否采用受控PC准入属于后续待批候选，不是本轮默认实施选择。
3. **存储与生命周期**：单实例工作区单文件，不建表；hide即禁读，物理清理随日志保留策略。需确认保留期限；不自动清历史。
4. **成本边界**：本轮已允许 SDK 执行事实与 ReadModel 必要内部恢复数据保留原始参数，压缩后续模型副本并抑制展示/重写/观测扩散；若要求源码绝不进入日志，需另审 SDK 接缝，不能在本方案中假定可实现。
5. **兼容边界**：变体、复制、分享、H5不执行HTML；本地交互状态在离屏卸载/刷新后重置；产物不可变，重做生成新ID。

## 12. 对概要设计的符合性与自审

平台定位、HTML核心/OpenUI保留、技术分离、同一Harness自主决策、专用工具、短Prompt、对话内嵌与单体全部遵循。没有增加UI Agent、微服务、通用组件平台或V2/V3预实现。存储选择及严格Directive语法属于V1细化。PC为当前验证范围；S2内部恢复副本已正式通过，保留期限仍待确认。S1现收敛为客户端准入缺口，保留已确认安全底线。

作者自审已修正文案冲突、仅压缩结果不压缩参数、同用户跨会话访问、把侧栏隐藏当物理删除、分享旧快照、重写独立模型链、主题重载丢状态等问题。剩余最大风险是S1；本文交付可审批设计，不冒充安全方案已经验证。独立Agent已完成全文与相关源码审查，三项必修意见已纳入下方记录；审批前不编写业务代码、不生成实施计划。

### 独立 Agent 审查记录（2026-12-10）

独立审查者 `design_review` 只读检查概要、本文与实际源码，未修改业务代码、未运行测试。结论：主体符合概要，未发现明显过度设计；以下三项意见已采纳，作为前述契约的明确补充。

- **终结失败也压缩**：§6.3 的模型请求副本压缩不仅处理 saved，也处理有可信终结失败结果的调用。以 `{status:"failed",reasonCode,bytes}` 替换 input/html 与 content 参数，保留 call id/name、真实失败结果及配对，不伪造 saved。仍执行中或恢复执行需要的原参数不能提前删除；原 SessionLog 不变。
- **生成预算早于工具校验**：256KiB 是保存上限，不是 SessionLog 或模型输出大小上限。建议 HTML 能力轮次使用模型支持的输出 token 上限（初始16384，须核对当前模型参数契约），并在现有事件接收路径对该工具的累计参数设置320KiB中断阈值（为 JSON 转义保留余量）。达到阈值请求取消该 Run、不给半成品 success；说明过大并降级，不能继续接受无限参数。SDK 可中断点、取消到达延迟和已经写入日志的字节数尚未验证，审批后实施前先证明该接缝；无法可靠中止时不得把工具maxLength声称为资源防护。若token预算与256KiB不匹配，实际允许内容以更小预算为准，不要求模型必须用满文件上限。
- **观测组合默认拒绝**：实际 `LangfuseTracingConfiguration` 使用 `setMaxAttributeValueLength(Integer.MAX_VALUE)` 并装配 `OtelTracingMiddleware`，因此存在完整内容导出风险。V1 在未通过脱敏验证前，HTML generation 与完整内容 Langfuse tracing 同时开启应由配置校验拒绝（灰度环境选择关闭内容 tracing，而不是默认继续导出）。解除条件须覆盖首轮模型输出、参数流、工具输入、结果、错误及重写路径；仅压缩后续 onModelCall 不足以解除。审计仍可保留工具名、ID、字节、摘要、耗时与状态，不记录源码。

审查同时澄清：概要要求的是必要资源限制与异常不拖垮聊天，并未明确要求硬CPU配额。本文不新增“绝对硬配额”为产品需求；iframe死循环对宿主可用性的实际影响需测试并提出可接受控制。自身导航外传仍是明确的网络安全缺口，S1不会因此澄清而解除。


### 2026-12-11 第一轮专项整改记录（f26e968，历史）

上层产品、Prompt、工具、存储与渲染架构已原则批准，不整体退回。本轮 S2 设计纠错已完成，尚未实施出口过滤；S1 获得原生 frame-src 阻断导航的正向证据，同时发现预览壳 WebRTC/STUN 仍可通信，尚未具备完整业务实施计划的安全前提。允许继续针对 WebRTC 能力限制及目标浏览器兼容做有限验证；不以此默认批准受管理客户端或新执行基础设施。

SDK 2.1.0-BETA1 源码核对：GenerateOptions 有 maxTokens/maxCompletionTokens；ToolCallsAccumulator 内 StringBuilder 累积参数未见专用 Artifact 字节限额；SessionRecorder.append 的16MiB pending buffer 是未提交缓冲限制，不是会话/Run 总量额度；SessionModels.stream 在 model/chunk 记录后才向外传播，取消以 cancelled 结束，但不回滚已经记录片段。本项目 cancelPending 是等待审批取消路径，不能当作任意正在生成 Run 的可靠硬中断。16384输出token与320KiB参数阈值仍是候选预算；真实模型是否遵守、SDK上游取消延迟及已持久化增长未动态验证，不得称已落实。

Langfuse 已定位真正内容捕获者：config/langfuse/LangfuseSpanEnricher.onModelCall 的 ModelCapture 收集工具参数片段，onActing 的 toolCallsJson 直接写 input，onAgent 亦记录输入输出；不仅是 SDK OtelTracingMiddleware 或 SpanLimits 配置。SDK OtelTracingMiddleware 负责 span、token统计及异常记录，本次未证明其单独导出完整 prompt。完整 tracing 互斥保持：在整个进程 HTML generation 与 langfuse.enabled=true 组合下默认拒绝启动/启用，避免不同用户轮次绕过；此项是待实施的配置契约，本轮未修改生产配置。解除互斥必须用本地内存 exporter/接收端证明首轮模型输出、参数流、工具输入、结果和异常均无源码；目前只静态核对，未运行 exporter。

本轮自审为独立于编写阶段的第二遍逐项核查，未调用其他 Agent。检查结果及证据限制记录在专项报告末尾；不冒充外部独立架构审批。


### 2026-12-11 最终安全专项验证记录

基准f26e968的S2整改正式通过，本轮未再次改动其契约。复用原probe，新增`--connection-matrix`运行6组对照；原results.json/resource-results.json保留为历史，当前证据在connection-results.json。官方依据、HTTPS条件、启动标记、接收端数据和客户端检测失败边界均见报告。候选头已在当前Chrome证明可抑制内层STUN；准入未成立，S1不整体关闭。完成作者第二遍自审，未执行正式业务编码或生产上线，也未将测试结果当作产品验收。
