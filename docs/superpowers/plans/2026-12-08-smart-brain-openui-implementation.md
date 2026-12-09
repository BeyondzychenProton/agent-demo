# 智慧大脑 Web OpenUI 架构完善：技术实施方案

| 项目 | 内容 |
| --- | --- |
| 状态 | **当前源码43b6191已补齐结果请求生命周期、所有带规则控件与日期表单；§19逐项列明已完成范围和剩余外部验收，生产另批** |
| 日期 | 2026-12-08，Asia/Shanghai |
| 仓库 / 设计分支 | `BeyondzychenProton/agent-demo` / `cursor/local-mcp-meeting-464a` |
| 审批修订时工作区 | `cursor/Generative-UI-Engine`；HEAD仍为下列设计基线，未自动切换分支 |
| 设计与源码基线 | `e37b2e710ace9b66bafa22dc2afac9f66fb774a7` |
| 设计输入 | 《智慧大脑 · Web Generative UI（OpenUI）架构完善设计 V1.1》，完整阅读 246 行 |
| 输入文件校验 | SHA-256 `2F2C272765541E0C61BBA13CA8FF2ABEB3159A35921A4499E5693D4F4DD6FC0E`；原件 `D:/download/2026-12-08-smart-brain-openui-design-v1.1.md` |
| 已读实施记录 | [会议 / 通用 OpenUI](2026-12-07-meeting-openui.md)、[通用审批](2026-12-07-generic-approval.md) |
| 本次交付范围 | 用户确认本地P0/P1及P2发布准备、材料维护、现有Notion任务更新和独立本地提交；不推送/部署/生产按需/扩大灰度/真实业务写入。历史证据见§15，最新见§16–17 |
| 独立技术评审 | 初稿已完成独立初审与复核；历史记录见第13.1节。本轮依据正式审批修订，未声称对本轮修订重新独立复核 |
| 正式审批 | 2026-12-08用户在本会话提供“附条件批准”；五项修订及D01–D10审批状态见第13.2节，不发送外部审批消息 |

## 1. 结论与证据边界

建议沿用现有 `openui-lang`、`ui_version`、官方共享库、`OpenUIReply`、ToolResult 和 `submitMessage`，原位补强。按需生成采用**一个平台内部只读工具 `load_ui_catalog`**，由 Agent 自主调用；它不注册成业务 Skill，不经过 `SkillFilter.only(name)`，也不读取任意文件。先完成安全和兼容底座，再灰度按需模式。

本次架构审批已认可总体路线；按批准条件收敛安全实现、补评4 KiB截断影响、隔离内部目录结果，并将原回滚版本C拆为C0/C1。文档修订不代表条件已通过实现验收：用户确认开始开发后才开展P0.1/P0.2及修订后的P0.3/P0.4；P0验收通过后进入P1，生产按需模式和灰度不得提前开启或扩大，P2生产发布另行审批。

首期不引入第二套 Renderer、UI Gateway、Node 运行服务、组件族加载框架、新数据库表或新业务工具入口。保留现有 H5 Web、表单、本地计算和会议旧目录。组件的安全收紧可能使危险资源显示占位，必须作为明确兼容变化审批，不能宣称对所有旧 DSL 无影响。

本文使用以下证据标记：

- **[事实]** 当前固定提交或本次只读检查可以支持的结论；实现存在不等于无缺陷、已部署。
- **[历史]** 仓库实施记录或 Notion 记录的自述，本次没有重跑其功能测试。
- **[建议]** 具体实施提案；是否获批按第13.2节判断。资源和性能数值仍是待实测校准的候选值，不因方向获批自动成为已验证阈值。
- **[待验证]** 必须在编码后或指定环境中补证，不能作为已通过项。

### 1.1 基线核对

| 检查 | 本次结果 | 影响 |
| --- | --- | --- |
| `git branch --show-current` | `cursor/local-mcp-meeting-464a` | 与用户指定一致 |
| `git rev-parse HEAD` | 完整 SHA 与设计基线一致 | 无需迁移到其他提交 |
| origin | `https://github.com/BeyondzychenProton/agent-demo.git` | 与指定仓库一致；另有独立 GitLab remote，不混用 |
| `git diff --stat <基线>` / `git diff --cached --stat` | 均为空 | 已跟踪文件无 staged / unstaged 内容差异 |
| 审批修订时再次核对 | 工作区分支已为 `cursor/Generative-UI-Engine`，HEAD仍为`e37b2e7…`；本实施文档仍未跟踪，其他已跟踪文件无差异 | 上述设计分支核对保留为初稿时事实；修订不切分支、不改源码基线 |
| 未跟踪内容 | `.agentscope/`、`.cursor/`、`.tmp-ds-ref/`、`data/`、`ag-ui/.tmp-*`、隔离工作区、一个 disabled 测试及历史 ZIP 等 | 不是本轮变更；不清理、不纳入实施范围 |
| 运行服务与实际迁移 | 未查询当前服务版本、目标 MySQL 或生产环境 | 不推断该 HEAD 已运行，不推断 V25 已应用 |
| 依赖 | package.json、lockfile 与已安装包逐项核对，见下表 | 保持版本；本轮不升级 |

| 依赖 | lockfile / 本地安装 |
| --- | --- |
| AgentScope | POM 为 `2.1.0-BETA1`；核对了本地该版本 core sources.jar 的相关 API，未重跑 Maven 依赖解析 |
| `@openuidev/react-lang` / `lang-core` | `1.0.0` / `1.0.0`，两处一致 |
| `@openuidev/react-ui` / `react-headless` | `0.18.0` / `0.18.0`，两处一致 |
| React / react-markdown / Zod | `19.2.8` / `10.1.0` / `4.4.3`，两处一致 |

### 1.2 本次已执行与未执行的检查

| 检查 | 结果 | 准确含义 |
| --- | --- | --- |
| Git 基线 / 差异 / `git diff --check` | 已执行；已跟踪差异为空，差异格式检查无错误 | 不代表编译或功能通过 |
| `npm run openui:check` | **已执行，失败** | 当前生成脚本按字节比较，工作区生成资产为 CRLF，生成结果为 LF |
| 三份资产的只读重新计算 | 两份 prompt 和 official.css 均仅在换行上不同；规范化 CRLF 为 LF 后与生成值相等 | 证明本次失败原因，不把失败改记为通过；未写回资产 |
| `git ls-files --eol` | 三份资产均 `i/lf w/crlf`；未发现 `.gitattributes` | P0 需限定范围固定换行策略 |
| 目录 API 只读枚举 | 已枚举安装版本的组件、空自定义 functions/actions、内置函数/动作及 schema | 不是浏览器安全或功能测试 |
| `npm test`、build、JUnit、Playwright、npm audit、性能、真实模型、OA、MySQL | **本次均未执行** | 仅在后续计划列出，绝不描述为本轮通过 |

当前 `sharedPrompt()` 为 288 行；含尾换行的 LF 生成值为 36,850 UTF-8 bytes，工作区 CRLF 文件为 37,138 bytes。这是字节基线，**不能转换成模型 token 数**。既有文档的 71 项前端单测、28 项相关后端回归、28 项 E2E、3 类模型语法抽查，以及约 2.07 MB 的 UI 分块均为历史报告。V25 当时仅隔离 H2 验证；历史真实预约闭环不证明该版本快照链已部署。

Notion 查询命中既有 OpenUI 任务，部分实施状态仍停留在旧 HEAD / 未提交描述；本次以 Git 与源码为准。读取到的 Operating Guide 标记 deleted，作为历史资料，不恢复或编辑它；不把其内容当作本轮授权。仓库计划按用户约定保留在仓库，不另建可从仓库恢复的 Notion 副本。

## 2. 当前源码现状及问题分析

后端 Java 路径若无特别说明，相对 `ag-ui/src/main/java/com/beyondzy/demo/`；前端相对 `frontend/`。固定源码入口在第 14 节。

### 2.1 已有链路

1. `threadStore.beginSubmission()` 默认固定 `uiVersion: "chat-ui-v1"`，输入框和 UI 复用 `submitMessage`、同步提交锁及同 requestId 重试。请求走原 `POST /api/sessions/{id}/turns`。
2. `ChatSessions.submit()` 在 Inbox 已接受记录中查找同 requestId，优先复用原 metadata；新轮次才调用 `OpenUiTurnMiddleware.metadata(uiVersion)`。该方法保存完整 prompt。Middleware 的 `onAgent` 识别新输入 / 工具恢复，`onSystemPrompt` 追加全文；未声明能力的新轮次不继承。
3. Harness 继续装配 Skill、MCP、权限、审批和 SessionLog。显式 Skill 在 `SkillTurnMiddleware` 中验证快照 hash，设置 `SkillFilter.only(name)`，并注入本轮正文。
4. Read Model 超过 **4096 UTF-8 bytes** 的正文变为前 **1024 code points** 的预览及 `details.text`；详情端点按内容版本分页读取。`WindowedTranscript` 保留虚拟列表和完整详情入口。
5. `OpenUIReply` 使用 ReactMarkdown + remarkGfm 识别 fence，创建流式 parser，使用官方 Renderer；有错误边界、16,000 JS 字符限制、Query / Mutation 拒绝、`toolProvider={null}` 和 `publishObservability={false}`。
6. `sharedCatalog` 扩展官方整库并新增 ToolResult；`sharedLibrary` 再合入 MeetingForm / MeetingResult 供历史兼容，包装稳定子节点身份。新目录不宣传会议专属组件。
7. `canSend()` 要求登录、原始完成回答、闭合块、最后一条消息、未提交和提交锁可用。`actions.ts` 将当前 Form / 显式 context 变成可见用户消息；草稿按用户 / 会话 / 原消息 / 块隔离，AuthGate 清理登录切换状态。
8. ToolResult 优先同轮在前完整卡片，否则调用既有鉴权端点。服务端要求真实完成回答、同轮在前、真实 callId、工具终态，返回已有结果，不执行工具。
9. 回答重写由 `AnswerActionServiceImpl` 单独调用 Model，工具列表为空、ToolChoice.None，结果存独立变体，不写回 SessionLog。分享由 CommonMark AST 转静态 HTML，移除 OpenUI fence。
10. 审批快照由服务端生成、冻结、恢复；OpenUI 表单不能替代 choice 或 approve。V25 是基线已有迁移，不能重复建表或补一套审批系统。

### 2.2 需要处理的具体差距

| 优先级 | 源码证据 | 问题与后果 | 建议处理 |
| --- | --- | --- | --- |
| P0 | `WindowedTranscript.tsx:158–175` | `plain` 虽识别 details，但 assistant 分支另写渲染判断，未对原始截断预览设门禁；预览内恰好闭合的 UI 可能被执行 | 显式传递正文完整性，截断原始正文仅纯文本详情，不自动拉全文 |
| P0 | `ToolResult.tsx:19–34`、`toolResults.ts:4–15` | 本地路径没有最终回答用途检查；effect 在 local 不存在时立即请求，未统一阻止过程 / 未确认流消息的数据读取 | 宿主与组件双重用途门禁；本地和远程用同一资格函数 |
| P0 | `sharedCatalog.ts:20`、已安装官方 schema | 整库包含图片、Markdown、URL 单元格、密码输入、pattern 及 Modal 等路径；仅关 toolProvider 不构成组件安全白名单 | 明确组件清单、受控属性、求值前 AST 和资源预算；封堵绕过宿主动作的加载路径 |
| P0 | `actions.ts:29–34` | open_url 仅检查 HTTP(S)，任意域名仍可外发；8000 限制发生在 stringify 后 | 外链动作缺省关闭；结构先验和有界序列化，字节与字符双预算 |
| P0 | `OpenUIReply.tsx:87–89`、`sharedLibrary.tsx:31–33`；安装包 `useOpenUIState.ts:412–424` | 外发回调已有 canSend，但本地 @Set 先 evaluate 再 store.set，onStateUpdate 是事后通知；禁用仅覆盖 Form/Button，不能宣称宿主已拦截全部动作 | 首期静态限制可执行 Set 子集并检查所有 state 写入点；保留采购数值累加和纯阅读分页 |
| P0 | `drafts.ts:14–25` | 内存最多 80 条，sessionStorage 无整体预算 / TTL，保存 source 与完整 state，未识别密码等敏感值 | 仅持久化允许的表单字段，不落完整 DSL / ToolResult，TTL 与总量上限 |
| P0 | `ToolResultResolver.java:13–29` | 返回完整原始结果；当前鉴权是会话历史归属，不是重新检查当前 MCP 权限 | 保留已知历史语义并提请数据负责人批准；不能单端添加“当前 MCP 权限”制造假安全 |
| P0 | 生成脚本 `:24–26`、`git ls-files --eol` | Windows 换行导致当前 openui:check 失败，进而阻断 prebuild | 统一 LF、摘要规范化；限定生成资产路径，不全库重写 |
| P1 | `OpenUiTurnMiddleware.java:24–28,49–51` | 每轮注入约 36.8 KB 全文，即便普通问答不输出 UI | 精简 bootstrap + 一次按需规范读取 |
| P1 | `threadStore.ts:130–140`、提交请求类型 | 没有独立生成 / 渲染 / 动作及 PC/H5 策略协商 | 复用 ui_version，增加可选 Web 渠道字段和只读能力响应 |
| P1 | `AnswerActions.tsx:77–81,148–170` | 复制完整所选版本的原文，可能包含 DSL；完整变体不能继承原条目的截断标记 | 复制走可读降级；正文来源 / 完整性按所选版本单独表达 |
| P1 | `AnswerActionServiceImpl.java:153–184` | 重写没有目录工具，也没有规范注入；不能假设重写稳定生成合法 UI | 本轮推荐新重写输出 Markdown；保留旧完整 UI 变体只读展示 |
| P2 | 历史报告与安装包 postinstall | 历史依赖告警未清零；安装遥测与运行时遥测是不同路径 | 当前 lockfile 重审，安装显式禁遥测、网络验证、同环境性能测量 |

以上为可定位的实现缺口及风险分析，并非全部已经构造攻击复现。除资产检查外，本次未执行这些场景测试。

## 3. V1.1 差异矩阵与设计修订

| V1.1 项 / ADR | 基线状态 | 本方案 | 分类 / 审批 |
| --- | --- | --- | --- |
| ADR-01 低侵入、现有消息链 | 已有 | 原位修改组件与 Middleware；不碰会话事实协议 | 保留 |
| ADR-02 官方共享目录治理 | 整库可用，缺明确安全范围 | 单一 schema 来源、组件与属性清单、AST 及动作双校验 | 待完善；安全策略需批准 |
| ADR-03 fence / ui_version / 两版本 | 已有 | 沿用 `chat-ui-v1`、`meeting-v1`；内部 catalog revision 独立，不增加 presentation_mode | 保留；不重复建设 |
| ADR-04 按需平台能力 | 当前全文注入 | 一个 ToolBase 工具 + RuntimeContext + onModelCall 过滤 | 新增薄适配；第 4 节 |
| ADR-05 本地交互、可见提交与 ToolResult | 已有 | 保留；收紧只读、数据读取与资源策略 | 保留并加固 |
| ADR-06 独立开关、渠道 | 无治理开关 | 服务端策略为上限；Web PC/H5 声明、渲染 / 动作门禁 | 待完善；默认值需批准 |
| ADR-07 单一资产、历史恢复 | 生成资产、完整 prompt 冻结已有 | 规范化摘要、不可变目录修订、新旧 metadata 判别 | 增量；不回写旧日志 |
| ADR-08 禁脚本和工具执行 UI | toolProvider 已空，提示禁止 | 解析前拦 Query/Mutation/Run、资源组件、原型键和未知动作 | 运行时闭环，不能只靠 prompt |
| ADR-09 证据与发布门禁 | 有历史报告，缺当前发布证据 | T01–T15、真实模型、MySQL / 依赖 / 性能 / 回滚报告 | P2 阻塞扩大灰度 |
| §6.1 长正文 | 有分块读模型，但 assistant 门禁遗漏 | 原文截断仅分块纯文本；完整变体单独判定 | 修补；不新增全文下载链 |
| §6.4 最小数据暴露 | 完整同轮历史结果 | 首期不扩权限；客户端有界选择不是服务端脱敏；条件性投影另列决策 | 数据负责人审批 |
| §6.5 分享 / 复制 / 重写 | 分享静态，复制原文，重写无工具 | 一致 fence 语义、可读复制、新重写 Markdown，旧变体只读 | 待完善 |
| §8 顺序 | P0→P1→P2 | P0 先发布兼容工具/资产和安全底座，P1 后开按需；减少回滚断层 | 建议调整 |
| V1.0 从零建 Renderer / 专用会议库 / 新能力字段 | 已过时，V1.1 已指出 | 废弃这类任务；不宣称逐条核对未提供的 V1.0 原件 | 不实施 |

### 3.1 值得明确修订的设计点

1. **不照搬 Kortix 的 system skill。** Kortix 文档描述目录按需 Skill，显式 skills 列表还需包含该 Skill。本项目显式 Skill 使用独占过滤；新增普通 UI Skill 会被过滤，放宽过滤又改变业务治理。改为平台只读目录工具，代价是一次额外模型工具往返及日志中的只读工具记录。它只借鉴渐进披露机制，不引入 Kortix DSL / SDK。见[官方文档](https://kortix.com/docs/sdk/genui)。
2. **目录加载不等于同一会话后续轮次免费。** 全文作为工具结果可能进入历史上下文；仅移出 system prompt 不能保证降低后续普通问答 token。必须在模型请求视图中压缩旧轮次的平台目录结果，原 SessionLog 保留原文。第 4.5 节给出限制范围与测试。
3. **最小语法准入，不建设通用求值与证明框架。** 固定版本提供tokenize / split / parseExpression；先以有限白名单和简单结构/大小检查拒绝危险构造，再交官方parser与Renderer。无法直接判定安全的Each、派生引用链和动态集合等拒绝或降级，不为支持它们实现类型推导或符号资源估算。
4. **保留流式能力，但划分纯展示预览与数据 / 外发资格。** 当前流消息常为 unconfirmed，不能提前赋予最终回答语义；纯预览可渐进出现，ToolResult 及外发必须等真实最终完成。这比提前回取后再禁用按钮可靠；代价是数据组件出现较晚。
5. **历史权限不是当前工具权限。** 只改 ToolResult 新端点无法撤回已加载卡片、详情或回答中的同份数据。若决定撤销后连历史也不可读，必须统一历史授权另行评审；本方案不伪装已实现。

## 4. 按需规范加载的具体实现

### 4.1 已核对的真实扩展点

已读取本地 `agentscope-core-2.1.0-BETA1-sources.jar` 中 `MiddlewareBase`、`ModelCallInput`、`Toolkit`、`ToolBase`、`ToolCallParam` 相关源码；同时核对[该 tag 的 ModelCallInput](https://raw.githubusercontent.com/agentscope-ai/agentscope-java/v2.1.0-BETA1/agentscope-core/src/main/java/io/agentscope/core/middleware/ModelCallInput.java)。

| 接口 | 已核对能力 | 使用方式 |
| --- | --- | --- |
| `Toolkit.registerAgentTool(AgentTool)` | 项目 CurrentUserTool 已采用 | build 前注册一个 OpenUiCatalogTool，禁止每请求修改共享 Toolkit |
| `ToolBase.builder().inputSchema(...).readOnly(true).concurrencySafe(...)` | 实际 2.1.0-BETA1 可用 | 无参数，additionalProperties=false；不接受路径 / URL / Skill / 任意版本 |
| `ToolBase.callAsync(ToolCallParam)` / `getRuntimeContext()` | 当前工具已经使用 | 从本轮 context 取可信 UI 策略，不从模型参数取用户或目录版本 |
| `MiddlewareBase.onAgent` / `onSystemPrompt` | 当前已采用 | 初始化本轮策略；只追加精简引导，旧已接受输入继续原 prompt 语义 |
| `MiddlewareBase.onModelCall(Agent, RuntimeContext, ModelCallInput, next)` | 当前 SDK 存在，input 为 messages/tools/options/model record | 构造新 input，仅筛本工具 schema、压缩平台目录历史；保留其他模型选项和工具 |
| `ToolBase.checkPermissions` / 本地精确 allow rule | CurrentUserTool、approvalPermissions 已有先例 | 对本只读静态目录允许，无能力时调用体仍拒绝；不增加 MCP wildcard ALLOW |

API 存在已验证；新工具在 Harness 挂起恢复、context 生命周期、模型请求过滤顺序中的组合行为**尚未验证**，必须通过 P0/P1 集成测试。无须依赖文档参考包的 2.0.4 API，也不升级 SDK。

### 4.2 资产与唯一来源

建议扩展现有生成脚本和 `sharedCatalog.ts`：

- 同一官方 schema + 一个平台策略清单，生成新的受治理目录 `openui/catalogs/chat-ui-v1/r1.txt`、精简 `openui/chat-ui-bootstrap-v1.txt` 和 `openui/catalog-manifest.json`。CSS 继续现有生成链。
- r1生成指导只宣传第6.2节允许的最小语法，不继续向模型提供已禁用Each/动态集合等用法；资产检查覆盖指导与运行时准入的一致性，不手工复制第二份组件schema。
- 清单包含 `uiVersion`、`catalogRevision`、UTF-8 LF 规范化 `sha256`、资源位置、schema 摘要、bootstrap 摘要及固定依赖版本。摘要不含时间戳，构建可重现。
- `chat-ui-v1.txt`、`meeting-v1.txt` 保留原兼容用途；不得把 r1 覆盖到旧资源后假定旧已接受 prompt 自动兼容。所有新旧资源在 `openui:check` 中检查。
- r1 一旦参与接受请求便不可覆盖；新修订新增 r2，保留仍可能挂起恢复的修订。首期只有单个共享目录，不按组件族切碎，不做资产服务器。
- **revision 只固定生成规范，不固定浏览器运行时。** 当前 Read Model 不携带 catalog revision，前端仍使用一个共享库；所以 r1→r2 仅允许运行时 schema 向后兼容的提示 / 治理修订。删除旧 props、改变组件位置参数或 DSL 语义等破坏性变化，必须另行批准新 ui_version 和前端历史选择 / 兼容适配，不得仅新增r2文件就发布。安全资源占位是明确披露的治理降级，不冒充无损版本恢复。
- `.gitattributes` 只针对 `ag-ui/src/main/resources/openui/**`、`frontend/src/components/openui/official.css` 固定 LF；生成脚本检查和 hash 使用明确 UTF-8 / LF 规范，增加 CRLF 等价检查。禁止全库 renormalize。
- 精简引导只说何时 UI 有价值、调用 load_ui_catalog 的方式、准确 fence、事实 / 审批边界和失败回退。普通问答可直接 Markdown；不含“必须先读目录”“缺多个字段就一定表单”等 SOP。

### 4.3 接受时元数据与执行时策略

以下为**新增建议契约**，不是当前已经存在的字段。沿用原 metadata Map，JSON / 原始 Msg 随 Inbox 保存，无新增数据库列或表。

```json
{
  "chat_ui_version": "chat-ui-v1",
  "chat_ui_policy": {
    "format": 1,
    "mode": "on-demand",
    "channel": "web-pc",
    "catalogRevision": "r1",
    "catalogSha256": "<UTF-8 LF 内容摘要>",
    "bootstrap": "<接受时固定的精简说明>",
    "policyRevision": "<配置发布标识>"
  }
}
```

`chat_ui_prompt` **只继续服务旧 inline / legacy 输入**；新按需输入不再把全文目录存进该字段。`mode=disabled` 可记录接受时关闭状态，用于故障定位；不把未声明版本的普通旧输入强制升级。

`ChatSessions.submit()` 的顺序必须是：验证会话与输入 → 查同 requestId 已接受命令 → 如有则原样复用 UI metadata → 否则按当前服务端策略决定并固定 metadata → 原 Inbox 提交。既有 selected_skill 检查和快照机制不改。前端重试也保留首次 uiVersion / uiChannel，不能随开关变化重新构造。

生成有效性是“接受时模式允许”与“执行时紧急总开关允许”的交集。紧急开关只收紧正在恢复的 UI 指导与规范读取，不改接受事实、Skill pins、MCP 权限或审批决定。发现目录丢失 / hash 不符时返回规范不可用并指示 Markdown，不重新执行任何业务工具。

### 4.4 目录工具契约与一次加载

```text
name: load_ui_catalog
input: {}  （禁止额外属性）
identity: RuntimeContext 中的 userId/sessionId + 已接受轮次策略
output 首次: {status:"loaded", uiVersion, catalogRevision, sha256, specification}
output 重复: {status:"already_loaded", uiVersion, catalogRevision, sha256}
output 不可用: {status:"unavailable", reasonCode, fallback:"markdown"}
```

工具属于**内部平台表达能力，非业务工具**：不注册为MCP工具、不访问业务数据或网络、不接收任意文件名、不产生业务审批。ToolBase的schema / callAsync / 精确本地权限规则共用同一工具名常量；仅对该静态只读能力允许执行，不配置MCP wildcard ALLOW。注册时检查名字冲突，冲突阻止新能力启用，不覆盖原工具。

**执行与展示分离：** SessionLog / Inbox保留恢复必需的真实callId、轮次、固定目录摘要和已提交结果；模型在本轮可以读取全文，前端不得展示或回取全文。沿用既有展示投影：由服务端根据真实已注册工具的精确身份识别内部记录，只输出“界面规范已加载/不可用”及版本、hash、状态等有界摘要，不把specification放进tool-card.result、正文详情块或旧快照响应。不能只在React隐藏卡片；展示缓存按既有格式失效机制重建，源日志不回写，不新增事件或通用工具分类框架。

必须核对所有既有Web出站通道：V2 view/content/events、旧`GET /api/sessions/{id}`及`/sessions/{id}/stream`、旧view/events和Web AG-UI适配。源码中旧snapshot直接序列化`sessions.snapshot()`，raw stream使用`sessions.events()`，因此仅修改ThreadViewAssembler不足以满足要求；在这些现有API/适配器的响应副本中按真实callId及原始调用名替换内部全文，保留cursor/事件类型/调用配对，不更改底层snapshot/events、日志或恢复输入。没有输出内部结果的分支不作无关改造，不引入通用脱敏服务。

ToolResult的本地来源选择、旧MeetingResult包装及服务端ToolResultResolver都明确拒绝该内部工具callId，即使其同轮在前、已完成且路径合法。模型不能把规范当业务事实引用。回答重写、复制和分享不得通过原始工具资料路径带出全文；重写组装上下文时跳过该内部结果或使用同一摘要，保留其他业务结果。内部执行失败安全降级Markdown，不进入choice或业务审批队列；前端业务执行计数/成功状态不得把内部加载计成业务操作。

`OpenUiTurnMiddleware` 将一个本轮状态对象写入 RuntimeContext：已接受策略、目录是否已提供、当前模型请求中是否仍有同摘要完整目录、失败标记。共享工具实例不存 mutable 用户 / 会话状态。一次加载锁在该对象中原子更新，目录全文一次成功；同批并发重复调用只一份全文。第二次及以后不再注入全文，并从后续模型请求 tools 中隐藏 schema，避免浪费有限 maxIters；不增加整个 Agent 迭代上限。

“只提供一次”不能错误地理解为“永久拒绝”。若审批重启 / 上下文压缩后，实际发给模型的当前轮次消息已无全文，允许**本次恢复执行最多补充一次**固定目录；同一模型请求中仍最多一份。通过已提交 tool-use ID 与工具名、输出摘要和当前轮次来识别，不只相信消息正文中的 status 或模型自称 loaded。日志中已完成调用不重跑；未完成目录调用可安全重读固定静态资产。对连续失败本次执行停用目录工具并退回 Markdown。

### 4.5 工具能见性与历史上下文成本

`onModelCall`只从`input.tools()`中过滤`load_ui_catalog`，绝不重新生成或扩大其他工具集合；非Web、能力未声明、接受策略未启用、紧急总开关关闭、旧inline输入或已载入目录时移除schema。callAsync独立核对已接受策略及执行时总开关。配置generation-mode只决定新请求的接受模式：切回inline停止新按需轮次，不使已接受的on-demand轮次丢失执行和恢复能力；紧急generation-enabled=false仍可收紧UI生成。没有读取shell / filesystem的退路。

全文工具结果进入SessionLog，供恢复与追溯。下一轮普通问答在**模型请求副本**中把旧轮次的平台目录结果替换为短收据；保留tool-use / result ID、名称、协议配对、消息次序，不删除整条混合MCP结果消息。只处理由真实平台工具调用及摘要验证的结果，不能按正文正则删除业务工具返回。原SessionLog与执行事实不改；面向前端的派生展示始终按第4.4节仅返回摘要。

当前轮次已加载全文保持到执行结束；重启从 Inbox 策略及真实提交结果重建 context。若 SDK 当前截断 / 压缩行为不能证明仍保有目录，按第 4.4 节有限补充，不无限循环。为避免误读旧目录历史造成强制 UI，普通新轮次 bootstrap 明确“旧结果仅是历史资料；本轮自行判断”。生成关闭时额外加入只输出 Markdown 的精简指导；该指导不等于内容拦截，渲染和安全仍独立执行。

独立评审核对安装的 Harness `2.1.0-BETA1` 存在 `ToolResultEvictionMiddleware`，在 ON_REASONING 阶段工作，默认 maxResultChars=80,000、previewChars=2,000；这是安装包字节码证据，不是本轮运行结果。P1 必须在真实装配下测试规范实际字符长度、原生 compaction / eviction、工具配对与一次补载组合。若补载也被挤出，当前恢复执行标记目录不可用并走Markdown，不再补载；不关闭全局压缩、不提高业务结果预算，也不开放filesystem作为补救。

### 4.6 新旧兼容矩阵

| 输入 / 恢复类型 | 规范处理 | 失败 / 关闭行为 |
| --- | --- | --- |
| 无 ui_version 的新请求 | 无 UI bootstrap、无目录工具，不继承上轮策略 | Markdown |
| 未知 ui_version | 保留当前新请求 400 拒绝行为，页面刷新能力后可重新提交 | 不静默改 requestId 重试；已接受请求先查原记录 |
| 旧已接受 `meeting-v1` / `chat-ui-v1` + chat_ui_prompt | 继续使用接受时原 prompt；不重新生成 / 替换它 | 紧急生成关闭时仅执行视图收紧为 Markdown，业务照原权限恢复 |
| 新 on-demand 输入 | 接受时固定 r1/hash/bootstrap，按需提供全文 | 无效目录有界失败、Markdown |
| 同 requestId 重试，期间改模式 / 渠道配置 | 复用接受 metadata；不重选目录 | 当前紧急限制仍可收紧执行，不改变 input fingerprint |
| 审批挂起后部署 r2 | 恢复原 r1；新请求才用 r2 | r1 资产缺失为发布错误，安全 Markdown 并告警 |
| 回滚到C1 | 保留完整loader执行、r1资产、format 1及恢复逻辑，不能只有解码器 | 先停止新按需接受；只有通过真实持久化/重启恢复测试的C1才可作正式目标 |
| 回滚到C0 | 仅P0安全底座，不保证新格式执行/恢复 | 新格式轮次启用后禁止作为正式回滚目标，不删除或改写日志绕过限制 |

### 4.7 普通问答与显式 Skill 时序

```mermaid
sequenceDiagram
  participant W as Web / submitMessage
  participant C as ChatSessions / Inbox
  participant M as OpenUiTurnMiddleware
  participant A as HarnessAgent
  participant T as load_ui_catalog
  W->>C: 原 turns API，requestId + 可选 ui_version / ui_channel / selected_skill
  C->>C: 查已接受请求；新请求固定 Skill pins 与 UI policy
  C->>M: 原 Msg / 恢复 metadata
  M->>A: 精简 bootstrap；按能力筛本平台工具
  alt 普通问答
    A-->>W: 原 SessionLog / Read Model / SSE → Markdown
  else UI 有助于完成用户意图
    A->>T: {}（显式 Skill 已选择也可用）
    T->>T: RuntimeContext 校验 / 固定目录 / 去重
    T-->>A: r1 规范全文
    A-->>W: 原 SSE → Markdown + openui-lang
  end
```

显式 `meeting-booking` 仍使用 `SkillFilter.only("meeting-booking")` 和原 hash；平台目录不在 Skill 仓库中。表单提交开启**新轮次**，不隐式延续显式 Skill；Agent 可按用户意图和当前授权继续处理。业务有限选择沿用 request_user_choice，写操作仍由原 MCP 与 HITL 策略决定。

## 5. 前端渲染、流式、长正文、历史与重写

### 5.1 正文来源契约

扩展 `AssistantAnswer` 向 children 传递的展示对象，避免继续靠两个 bool 推断：

```ts
type AnswerDisplay = {
  text: string;
  versionKey: string;               // original 或实际变体 ID
  source: "original" | "variant";
  completeness: "full" | "preview";
  phase: "streaming" | "completed" | "incomplete";
};
```

该类型是前端展示契约，不新增读模型事实。原始 full / preview 来自 `entry.details.text`；完整变体来自 variants API 的 COMPLETED + text，不能继承原条目的 details。源回答 `purpose` / `completion`、`inProcess` 与所选版本分别传入资格判定。版本 key 纳入 draft / request cache / 组件挂载键，变体切换不使用前一个变体状态。

### 5.2 渲染资格矩阵

| 内容状态 | OpenUI 展示 | ToolResult 本地 / 远程 | 外发动作 / 持久草稿 |
| --- | --- | --- | --- |
| 完整、最终、完成的原始回答 | 安全 parser + Renderer | 同轮在前来源，按第 7 节 | 仅最后一条原始回答、当前会话且可提交；允许时保存合规草稿 |
| 旧的完整最终原始回答 | 安全只读展示 | 允许当前拥有者读历史；不重跑工具 | 禁外发；仅阅读分页 |
| 完整已完成变体，原回答可验证最终完成 | 安全只读展示；不继承原预览标记 | 以原 answerId 验证来源，变体不能自填 turnId / answerId | 禁外发、不落变体草稿 |
| 原始 details.text 预览 | **不创建 OpenUI parser / Renderer**；原详情分块纯文本 | 0 次读取 | 禁止 |
| streaming / unconfirmed | 通过完整性与预算校验的纯展示预览；控件 inert | **本地也不读取，远程 0 请求**；显示占位 | 禁外发、不保存敏感草稿 |
| commentary / inProcess / incomplete / failed / 来源未知 | 文字与静态代码降级 | 0 次读取 | 禁止 |
| 渲染开关关闭 / 匿名分享 | 可读 Markdown 降级，不 import UI runtime | 0 次读取 | 禁止 |

流式预览是建议保留的兼容选择：继续已有稳定节点、前向引用和最近一次有效 frame，但外层设 inert / 只读防交互，ToolResult 改为用途占位，禁任何资源加载组件。最终分类为 commentary 时撤掉预览并显示文字；最终完整校验失败时降级，不保留一个看似可提交的旧有效 frame。若纯预览无法通过安全 / 性能验收，评审可选择“全部流式 UI 占位到完成”，这是明确功能取舍。

### 5.3 fence 与流式身份

- 保留 Markdown AST 的顶层 `openui-lang` 判断；正则只做懒加载候选检测，不决定执行。规范化语言 info / fence 闭合语义，遵循官方 Markdown AST，普通四反引号 text 示例、引用 / 列表中的代码不得执行。
- 新增小型 `markdown.ts` 处理活动 fence 分类与静态替换；前端 UI、复制和禁用渲染路径复用。后端仍用 CommonMark，实现同一组 JSON fixture 的语义，不引入跨 Java / TS 运行时共享服务。
- 保留块身份 `消息 + 块位置 + 真正替换 revision` 和 `renderStable()` 的语句身份；追加不换 key，真正替换、会话或版本变更清空该块旧 frame / draft。不要以每个 contentVersion 重建流式组件。
- 同一块 / 回答预算在任何 parser、Renderer、远程读取前生效；流式合并在最多每帧一次更新，切换回答时取消待执行 frame。
- 普通 Markdown 不加载 OpenUI runtime；关闭渲染需要轻量 AST 降级依赖，不经 sharedLibrary。`markdown.ts` 的解析依赖仅在候选 fence / 复制降级需要时动态导入；WindowedTranscript 的资格判断不得通过 value import 提前载入包含 lang-core 的 policy.ts。历史 fence 的源码仍可在纯文本详情阅读，默认复制 / 分享不输出活动 DSL。

### 5.4 长正文与有界详情

保持 ReadModelStore 的 4096 bytes、1024 code points 和分页规则。测试恰在 4095 / 4096 / 4097 bytes 的中文、emoji 和 fence 边界。原始正文一旦有 details.text，哪怕预览里有完整小块，也整条禁止活动解析，避免局部结果被误当全回答；提示“完整内容可分块查看”。不自动拼接所有内容页，不引入全量 answer 下载到渲染器的旁路。

可用完整变体或已有复制 API 获取全文的事实不授予大正文默认活动资格。完整变体也需遵守每块 / 每回答预算。后续若需要大原始 UI，应单独评审“显式有界加载完整内容”，不能擅自提高读模型窗口或大小限制。

**审批新增的实际展示评估：** P0.2先用既有会议/采购/工单fixture走真实Read Model投影和浏览器，逐条记录完整助手正文UTF-8 bytes、是否有details.text、DSL合法性、最终是否展示及降级原因；不只测4KiB边界。P1的真实模型代表样本继续同样统计，鼓励紧凑组件程序、减少重复文字/数据并用ToolResult引用真实结果，不强制UI输出，也不能为提高成功率偷偷裁掉关键信息。

至少分别报告：`合法UI率=含合法UI的回答/主动尝试UI的回答`；`正文截断率=有details.text的回答/含合法UI的回答`；`实际展示率=完成UI展示的回答/含合法UI的回答`，并按业务、显式Skill、PC/H5分组；同一回答多块不重复计分母，未尝试UI单列。T04安全边界不因展示率降低而放宽。既有典型fixture若因截断无法展示，或模型样本同一场景反复被截断，应报告次数/分母并暂停该场景扩大；仅提示压缩仍不足时提交“有界完整正文加载”专项设计。不能未经审批提高4096-byte门槛、自动拼接所有详情页或用重写API绕过限制。本轮只制定评估任务，没有新增展示率实测结果。

### 5.5 重写、复制与分享

推荐本轮**新重写结果为 Markdown**：在已有重写提示中明确不要新增活动 UI fence；工具列表仍为空，模型若输出活动 fence，按语法树转换成静态提示 / 可读正文，不借此加载目录或执行工具。保留旧完整变体的只读渲染能力，内容版本、评分 hash、源日志均不变。若架构负责人要求“重写仍生成 UI”，需批准额外的固定规范注入与预算方案，不能让重写走完整业务 Harness。

复制仍先从原 variants API 读取**所选完整版本**，再用轻量 AST 移除活动块、保留外围文字并加入“交互或可视化内容仅在原会话中查看”。不读取草稿、不从 ToolResult 自动追加敏感结果；没有外围文字时给出明确提示，不伪造摘要。首期不新增“复制 DSL”按钮。

分享仍由后端静态快照、CSP、escapeHtml / sanitizeUrls 处理，将“交互表单”改为通用提示；与前端共用测试语义，包括倾斜 / 未闭合 fence 的降级。匿名页没有 runtime、表单、草稿或鉴权 ToolResult 请求。既有撤销、快照和访问过期规则继续回归。

## 6. 组件、函数、动作、URL 与草稿安全

### 6.1 实际组件清单及建议策略

本次按安装版本实际枚举。下表覆盖当前共享库全部组件；额外两项 Meeting* 为历史运行时。A=允许但仍受预算 / schema / 动作限制，G=需要专门属性或渲染包装，D=本轮新目录不启用。**这是提审清单，不是已完成安全审计。**

| 策略 | 组件 |
| --- | --- |
| A：容器与阅读 | `Card, CardHeader, Stack, Tabs, TabItem, Accordion, AccordionItem, Steps, StepsItem, Carousel, Separator` |
| A：文字与标识 | `TextContent, Callout, TextCallout, InlineHeader, Label, TagBlock, Tag, Icon, Text, BoldText, IconText` |
| A：受预算数据展示 | `Table, Col, BarChart, LineChart, AreaChart, RadarChart, HorizontalBarChart, Series, PieChart, RadialChart, SingleStackedBarChart, Slice, ScatterChart, ScatterSeries, Point` |
| G：本地表单 | `Form, FormControl, TextArea, Select, SelectItem, DatePicker, Slider, CheckBoxGroup, CheckBoxItem, RadioGroup, RadioItem, SwitchGroup, SwitchItem, ChipItem, Chips, OptionCard, OptionCards`；所有写入点均需setter前限制，不能仅包Input |
| G：交互入口 | `Input, Button, Buttons, IconButton, EditableTable` |
| G：富文字 / 代码 | `MarkDownRenderer, CodeBlock` |
| A：非资源型复合展示 | `EntityList, ListBlock, ListItem, MetricIndicatorInline, MetricIndicatorWithStrikethrough, SnippetCardItem, SnippetCardBlock, OverviewCardItem, OverviewCardBlock, ContextCardItem, ContextCardBlock, CompositeCardItem, CompositeCardBlock` |
| D：远程资源或覆盖页面能力 | `Image, ImageBlock, ImageGallery, ImageText, ImageTextLarge, VisualCardItem, VisualCardBlock, Modal` |
| G：真实结果引用 | `ToolResult`，维持原严格 props，无模型 rows / success 覆盖 |
| G：历史兼容 | `MeetingForm, MeetingResult`，不进入新提示；同样用途 / 数据 / 动作预算；共享包装在无结果资格时禁止挂载 MeetingResult |

D 组件在新规范移除，在历史渲染用安全占位保留周边文字，不能为“兼容”继续请求旧图片 URL。其余复合组件也必须源码核对所有 URI / image / link 属性；若发现隐含外发，改为 G 包装或 D，清单变更要连同差异与历史影响送审，不自动认定表中 A 已安全。

G 包装要求：Input 不提供 password 类型；任意模型正则不进入运行时，仅保留审核过的固定 pattern 白名单。首期包含现有会议 fixture 的精确字面量 `^[0-9]*[05]$`，输入先限制为最多10位数字，再使用仓库固定编译规则；不能将模型给出的任意字符串交给 RegExp。required / min / max / 长度校验继续保留；原Skill/工具仍负责会议时长等业务规则，不把该通用数值格式升格为业务授权。EditableTable 的 url 单元格按纯文本展示；MarkDownRenderer 使用宿主安全 Markdown、skipHtml、禁内嵌图片及受控链接，不得嵌套激活第二层 UI；CodeBlock 限长且不执行；所有可动作组件统一接受只读资格，包括 IconButton 和嵌套复合卡片。

组件库提示、toJSONSchema 与运行时注册范围同源。固定版本 `LibraryExtension.components.remove` 会清理父组件 union 和 componentGroups，但当属性的可用类型被删空（包括 optional Image 属性）时会抛错；须先以官方 `override` 缩窄该父组件属性，再 remove，并校验生成 schema 的引用闭包。不得直接删 `$defs` 字符串制造悬空引用。旧兼容库保持独立入口选择，危险资源仍执行同一安全底线。

### 6.2 解析前与求值前治理

**审批修订：优先官方运行时 + 组件白名单 + 可静态验证的最小语法子集。** `policy.ts`只做有限准入检查，调用官方公开的tokenize / split / parseExpression检查语法形态，实际解析、求值、状态和渲染全部交给既有官方parser / Renderer。不开发通用DSL求值器、通用类型推导、符号执行、拓扑成本传播或完整资源证明框架，也不fork SDK。固定版本自带内置函数，`library.functions={}`不等于禁函数，须显式限制允许语法。

| 首期支持 | 最小检查方式 | 拒绝或降级 |
| --- | --- | --- |
| 白名单组件、文字/表格字面量、有界Form与ToolResult引用 | 官方schema验证 + 字节、token、深度、节点/集合数量直接计数；所有声明都检查 | 未知组件、脚本、Query/Mutation/Run、原型键、动态对象索引、任意正则 |
| 命名组件之间的组合引用 | 有限遍历发现循环；按每次引用计组件数量，达到上限立即停止；不实际展开求值 | 循环、过深/过多引用；不做复杂展开成本推导以接受更宽语法 |
| 字面量初始化的标量`$state`，采购数量的简单数值计算 | 只接受已登记数字状态与数字常量的固定算术形态，例如`$qty * 10`；显示字符串仅固定前缀+一个受限标量/数值表达式 | 派生标量别名链、重复字符串拼接、动态集合构造；`a="x"; b=a+a; c=b+b`直接拒绝，不计算其增长上界 |
| `Set/Reset`、最多一次ToAssistant | Set目标必须是同块字面量声明的标量；首期数值更新仅常量赋值或`$qty + 1`一类固定增减，枚举/boolean仅有限字面量赋值；Reset回到已验证默认值 | 字符串/数组/对象累加、Form容器赋值、动态目标、跨块状态、多个外发动作；Action最多4步 |
| 必要纯数值内置函数 | 先保留固定形态的`Round/Abs/Floor/Ceil`，参数只来自上述数值子集；新增函数只有典型场景实际需要且能用直接规则限制时再加入 | 首期不支持Each、Sort/Filter、嵌套集合函数和动态遍历；不为接受它们引入证明器 |

上述增减/算术检查是几种固定AST形态匹配和声明名/字面量类别表，不是通用类型系统；复用现有采购`$qty+1`、`$qty*10`，会议Form和工单ToolResult不依赖更宽语法。若现有受控样例需要额外简单形态，先列出样例与直接限制，局部补充并测试；无法用小规则安全支持则降级并报告，不扩大到通用解释器。

SDK中Set先求值再store.set，onAction / onStateUpdate不充当执行前拦截器。因此不安全语法必须在Renderer挂载前拒绝；同时检查所有按钮、控件和旧草稿，避免另一路把数字状态改成字符串。Form字段与本地标量state命名空间隔离；G控件复用官方组件/公开字段setter，在写入前施加长度、类型及选项集合限制，集合控件只能改已有有界单元格。普通输入2,000字符、TextArea8,000字符等仍是待测候选值；不可仅在提交或保存草稿时截断。

先做源文本/词法结构限额，防止递归parser接收过深输入；流式未完成形态只占位或保留先前安全frame。最终必须完整、无unresolved/非warning错误且闭合。拒绝只影响当前块，并保留文字/静态提示，不因为“只读”继续挂载仍会求值的危险程序。安全子集用于所有历史DSL；官方API不足以安全约束的能力默认禁用，返回专项评审，不新增Worker/沙箱或运行服务。P0验收须证明现有三类典型业务继续可用，并评审新增代码量/规则数量，防止实现再次膨胀。

### 6.3 初始资源预算（建议值，P0 测量后批准）

| 资源 | 初始上限 | 原则 / 验证 |
| --- | --- | --- |
| 活动块 | 每回答 8 块 | 不限制普通 Markdown；超出块静态降级 |
| 每块 DSL | 保留 16,000 UTF-16 code units，同时 ≤64 KiB UTF-8 | 不降低原字符上限；双预算防歧义 |
| 每回答 DSL | ≤128 KiB UTF-8 | 原始长正文仍先服从 details 门禁 |
| token / AST / 声明 | 每块 12,000 tokens、2,000 AST 节点、200 声明、深度 32 | 词法先计嵌套，AST 迭代检查；防循环和展开爆炸 |
| 标量表达式 | 仅第6.2节固定形态与受限输入 | 不实现DAG物化成本/求值步数证明；复杂派生链、字符串倍增和动态集合直接拒绝 |
| 组件引用 | 每块 500、每回答 1,000 | 简单有界遍历计每次组件引用，触顶停止；Each/动态展开首期禁用 |
| 数组 / 表格 / 图表 | 集合 1,000 项；普通表格 20 列、100 行；图表 8 series / 总 1,000 points | 超限明确提示，不静默编造抽样结果 |
| 动作提交 | 保留 ≤8,000 JS 字符，新增 ≤32 KiB UTF-8、深度 8 / 200 字段 | JSON 序列化前验纯 JSON；循环、BigInt 等失败只显示局部错误 |
| ToolResult | 20 列、100 行、cell 2,000 / JSON 32,000 字符 | 沿用已有展示预算 |
| ToolResult 回取 | 既有结果 ≤512,000 JS/Java 字符；附加响应 ≤2 MiB UTF-8 | 先测实际编码，不能将字符限制误写为 bytes |
| 单回答结果读取 | 最多 4 个不同来源、并发 2、缓存总量 ≤2 MiB | 按真实 sourceKey 去重；超限指向原记录，禁止自动重查业务 |
| 草稿 | 内存沿用最多 80 条；单草稿 32 KiB、sessionStorage 合计 1 MiB / 40 条；24 小时 TTL | 值为可调建议，现有场景回归后决定；不包含完整 source / 结果 |

预算不是压测结论。D10仅批准验收方向，资源及性能数值以实测报告校准并记录，不自动成为获批阈值；既有Read Model 4096-byte限制不随之调整。用会议表单、采购本地测算和工单fixture测量，不得为了套阈值删除典型能力。同步求值不能靠setTimeout中止；恶意构造优先在求值前拒绝，允许的最坏样本仍需实测，超时则收紧语法或阻塞发布，不扩建证明框架。

### 6.4 URL 与外发动作

推荐模型 OpenUrl 动作默认关闭。若批准开放，只允许 HTTPS 精确企业主机白名单、无 username/password、无非批准端口，拒绝 IP 字面量、localhost、协议相对 URL、非 HTTP(S)、未知协议与相似域名后缀；对 punycode / 规范化 host 做精确比较。每次动作在 UI 显示规范化目的主机，用户点击才打开，使用 noopener,noreferrer，不把 context / 表单 / 工具结果拼入查询串。首期不做外链探测请求或服务器代取；重定向的后续目的地不受宿主控制，企业域名策略需对可信重定向作承诺，否则保持关闭。

外链不等于普通会话确认；默认关闭时不弹多余确认对话框。允许的 ToAssistant 继续原提交锁、最后一条完成原文和未提交校验；失败 / 超时使用原 requestId，不发第二个命令。相同回答多块连按也只受理一条。

普通 Markdown 的现有链接策略不在本次扩大范围；OpenUI 内部 Markdown / 图片 / URL 单元格不得借其绕过新 UI 资源策略。测试要拦截浏览器全部非宿主请求以验证实际零外发，不能只 mock dispatchAction。

### 6.5 草稿与账号隔离

2026-12-08缺陷修复补充：当前没有可信宿主场景/字段契约，字段名白名单不能构成批准。因此模型表单值全部仅内存；format=3仅存摘要/TTL/submitted，旧format=2所有字段剥除且不再恢复。普通字段刷新后回到DSL默认值，虚拟行卸载/重挂的有界内存恢复保留；不新增策略框架。后文为设计审批要求，具体实现/证据以本条及§16为准。

继续使用用户 / 会话 / 原消息 / 块 identity；真正正文替换、变体切换、退出或换账号清理对应状态。新增持久化格式版本与 TTL，旧 sessionStorage 格式读取时做大小 / 类型检查；不可信或含敏感值的旧草稿丢弃并提示，不修改业务记录。

持久化仅允许当前原始可交互 Form 的普通字段值，剔除 password、工具结果、本地私有 $state、凭证与完整 DSL；当前不提供密码组件。source 用摘要及追加兼容标记做身份校验，内存可保留有界的旧 source 以维持追加判断。不能仅用字段名猜敏感性就宣称完成业务脱敏；涉及人员敏感资料的持久化需按字段政策决定，未批准默认仅内存。存储失败、配额失败、JSON 损坏不影响登录和已经确认的 HTTP 回执。

多标签草稿按 sessionStorage 隔离，不承诺跨标签同步；复制标签页初始副本不授予提交资格。跨设备、关闭标签后恢复和新持久化服务不在范围。

## 7. ToolResult 数据契约与权限

### 7.1 复用原接口

```text
GET /api/v2/threads/{threadId}/tool-results/{toolCallId}?answerId={原始条目ID}
response: {sourceItemId, toolCallId, turnId, name, status, result}
```

保留原 props `ToolResult(toolCallId, path?, columns?, view?)` 和严格 JSON Pointer，不增加 rows、URL、用户、会话或成功状态参数。answerId / turnId 均取宿主真实上下文；变体仍绑定原始完成回答；模型不得覆盖。工具 output 中伪 UI 对象作为文本，已 completed 但业务 INVALID_ARGUMENT 不标成功，CREATED / VERIFIED / verified 保留原值。

前端新增统一结果资格判定：当前认证用户、源回答最终完成、正文完整、非过程、允许渲染。`localToolResult` 与组件 effect 都执行；本地合法结果才可直接显示，远程端点继续独立鉴权。修复不能只让 API 返回 410，却继续从已加载卡片泄出同份数据。

资格还须排除内部平台目录工具：本地卡片匹配和服务端Resolver均按真实工具身份拒绝load_ui_catalog来源，不允许用path/columns引用其全文或摘要作为业务结果；旧MeetingResult不得绕过。内部目录详情响应仅有摘要的约束见第4.4节，这不是新增业务数据权限体系。

缓存以 user / thread / original answerId / 内容版本 / toolCallId 为 key，当前生命周期内 promise 去重；不共享用户全局结果。离开会话、换账号、结果版本改变、开关关闭时 AbortController 取消并清缓存。缓存 TTL 建议 5 分钟；引用同来源不同 path 不重复请求。失败无自动业务重试，网络读取最多一次显式重试，不做挂载无限重试。

### 7.2 历史授权与最小暴露决策

**现有事实：** AuthRequests + `sessions.assertAccessible` 限制会话拥有者；Resolver 进一步限制真实完成回答及同轮在前工具。当前端点不重新查询当前 MCP 授权，也没有按敏感字段过滤；浏览器 path 选择只影响展示，无法收回已下载的字段。

**D06批准的政策：** 保留“当前可读会话历史的拥有者可读该历史的既有业务结果”的现有授权语义，不新增权限、不扩大回取尺寸，不用UI引用产生查询。load_ui_catalog属于内部平台资料，按第4.4节排除，不借历史归属作为业务结果开放。生产数据开放仍须数据治理负责人确认；本次附条件批准不代替该确认。

若企业要求按字段最小暴露，增加的是**原端点的可选有界投影**，不是新业务服务：在保持旧客户端契约的同时，受治理新客户端提交选定 path / columns，服务端从已授权原始数据执行同等 Pointer 及字段策略，返回原值、来源和截断标记。具体配置必须复用企业真实数据政策；没有政策不得自创“敏感字段黑名单”。该条件性方案需先批准 API / 数据语义及本地卡片同源过滤，未批准不纳入 P0 开发。

若企业要求“当前 MCP 权限撤销即撤回所有历史”，必须覆盖 view、content、variants、分享和客户端已加载缓存，属独立数据治理变更；仅在本端点加一次当前工具检查不能满足，应阻塞扩大 UI 发布并另立设计，不绕过本轮审批。

## 8. 独立开关、Web 渠道与兼容

### 8.1 配置与协商建议

配置复用 Spring application.properties / 部署环境覆盖，不建设配置中心或管理表。新增 `OpenUiPolicy` 作为小型不可变配置与策略解析类。

```properties
# 提审示例，不是当前已经存在或已写入的配置
chat.openui.generation-enabled=false
chat.openui.generation-mode=on-demand
chat.openui.render-enabled=false
chat.openui.interaction-enabled=false
chat.openui.open-url-enabled=false
chat.openui.pc-enabled=false
chat.openui.h5-enabled=false
chat.openui.rollout-user-ids=
chat.openui.policy-revision=disabled
```

新安装缺省关闭；现有环境初次值按负责人批准的范围显式配置。P0/P1只在隔离/批准的非生产验证环境推进，生产按需模式和灰度不得提前启用或扩大，P2生产发布另行审批。C1默认generation-mode=inline（新按需接受关闭），但仍具备已接受新格式的完整执行/恢复能力；generation-enabled是可进一步收紧的紧急总开关，两者不混用。H5独立决定，保留其源码和历史阅读能力。

新增鉴权只读 `GET /api/chat/ui-capabilities?channel=web-pc|web-h5`，返回 `uiVersion? / generationEnabled / generationMode / renderEnabled / interactionEnabled / openUrlEnabled / policyRevision`；不返回业务权限、完整目录、配置用户列表或凭证。AuthGate 后读取，内存缓存、账号隔离；失败默认新请求不声明 UI 能力，并可读文本降级。

沿用 `SubmitTurnRequest.ui_version`，可选新增 `ui_channel`；前端在首次 beginSubmission 固定它，与 requestId 一起保存。旧请求无 ui_channel 时对已接受输入复用原 metadata；新旧 Web 兼容请求按经批准的 legacy 默认策略处理。未知 channel 不授予 UI，普通消息仍可提交。能力字段只是表达能力，任何用户都不能用它扩大工具 / 数据权限。

当前 H5 由 `?view=h5` 控制，同一 Web 应用不能可靠把 PC/H5 声明当安全凭证。渠道开关用于产品灰度；服务端还用认证用户白名单限制新能力。若需要对某类终端构成强安全隔离，需网关路由 / 部署隔离另行设计，不能靠 User-Agent 或新签名 token 假装解决。

### 8.2 组合行为

| generation | render | interaction | 行为 |
| --- | --- | --- | --- |
| 关 | 开 | 开 | 新请求不获目录；已有安全 UI 可展示和按原资格提交，明确保留历史交互 |
| 开 | 关 | 任意 | 新页面不声明可渲染能力，服务端不为该新请求生成 UI；旧输出静态可读，无结果回取 |
| 开 | 开 | 关 | 生成只读表达；控件不能外发或改变已保存草稿，阅读分页仍可用 |
| 开 | 开 | 开 | 仅批准渠道 / 用户、最后完成原文可交互；外链另关 |
| 关 | 关 | 关 | 纯文字模式；业务工具、choice、HITL 和日志正常运行 |

有效动作开关是 render 与 interaction 的交集，不能因 interaction=true 加载已关闭 runtime。生成 / 渲染 / 交互按不同职责独立配置，组合冲突需校正并出指标，不联动改变业务审批策略。

| 边界 | 职责 | 不能代替的控制 |
| --- | --- | --- |
| UI能力与灰度开关 | 决定是否提供生成指导、展示和交互；用户/渠道名单仅控制能力投放 | 不授予会话、结果、Skill或MCP访问权，客户端伪造/开启标记不扩大权限 |
| 服务端数据授权 | 继续AuthRequests、会话归属及原始完成回答/同轮来源校验；内部平台资料排除 | render关闭不能代替API鉴权，render开启也不能跳过数据校验 |
| 业务工具权限与HITL | 继续现有Skill pins、MCP当前授权/ASK-AUTO和业务审批 | UI点击、ToAssistant、loader成功均不代表工具授权或审批同意 |

不新增业务权限表、OpenUI角色/ACL服务或第二套审批。服务端仍强制原有数据和业务控制，前端门禁只负责表达与体验，不能作为安全授权证据。

配置通过既有部署发布 / 滚动重启生效；浏览器在窗口重新激活及可见时每 30 秒刷新能力，策略关闭立即取消回取 / 清缓存 / 禁动作。旧页面已有 JS 不能靠服务端远程撤销本地显示，真实数据接口和业务写入授权仍由后端强制。紧急收敛目标是策略部署完成后 60 秒内在线可见新页面生效；端到端运维回滚目标 10 分钟，需演练验证，不承诺当前支持热配置。

## 9. 计划文件清单与职责

**本轮仅更新本实施文档。以下代码 / 配置文件是按附条件批准边界、待用户确认启动后实施的清单，不代表已经修改。** 测试优先扩展既有文件；无数据库迁移新增，无代码文件删除。表中的条件性投影/历史权限变更不在本次批准范围。

### 9.1 后端与生成资产

| 操作 | 文件 | 具体职责 / 影响 |
| --- | --- | --- |
| 新增 | `ag-ui/src/main/java/com/beyondzy/demo/config/chat/OpenUiPolicy.java` | 小型配置、接受策略 / 格式版本解码、目录 manifest 加载与 hash 校验；本轮 RuntimeContext 状态类型可内嵌，避免新服务层 |
| 新增 | `ag-ui/src/main/java/com/beyondzy/demo/tools/OpenUiCatalogTool.java` | 内部平台只读ToolBase，非MCP/非业务审批；上下文限制、原子去重、固定目录、失败回退，C1才具备完整执行/恢复 |
| 修改 | `config/chat/OpenUiTurnMiddleware.java` | 保留旧 prompt 分支；新 bootstrap、onModelCall schema / 历史目录请求视图过滤、恢复状态重建 |
| 修改 | `session/ChatSessions.java` | 工具 build 前装配、精确权限规则、submit 接受策略、复用原 metadata；不重写执行或日志协议 |
| 修改 | `config/chat/ChatConfiguration.java` | 注入同一配置实例；沿用现有构造 / 测试装配的兼容重载 |
| 新增 | `web/chat/OpenUiCapabilitiesController.java` | 鉴权只读 Web 能力协商；禁止目录 / 业务数据返回 |
| 修改 | `web/chat/req/SubmitTurnRequest.java`、`web/chat/ChatController.java` | 可选ui_channel转交原submit、保留重载；旧snapshot/raw SSE及view/events的出站副本只保留内部目录摘要，cursor/配对不变 |
| 修改 | `readmodel/ToolResultResolver.java`、`web/readmodel/ReadModelController.java` | 保留原鉴权/来源限制，拒绝内部目录来源；不经详情路径泄出全文；有界投影仅另获批准后实施 |
| 修改 | `readmodel/ThreadViewAssembler.java`、`display/DisplayViewStore.java`及必要的`readmodel/ChatItems.java`格式常量 | 在已有展示投影中将精确内部工具身份映射为安全摘要，按原格式失效机制重建缓存；不改日志/会话事实或读模型协议，不建通用分类框架 |
| 核对并仅按需修改 | `agui/AguiEventProjection.java`、`web/agui/AguiController.java` | 若既有Web适配输出内部结果则在出站副本变为摘要；不改AG-UI协议、不扩展其他客户端 |
| 修改 | `service/chat/impl/AnswerActionServiceImpl.java` | 新重写默认Markdown、活动fence静态降级；上下文组装跳过内部目录全文或取摘要；仍零业务工具 |
| 修改 | `service/chat/impl/ChatShareServiceImpl.java` | 通用只读提示及 fence fixture 一致性；不加载 Renderer |
| 修改 | `ag-ui/src/main/resources/application.properties` | 有注释的独立开关；不编辑含敏感值的 application-local.properties |
| 新增生成 | `ag-ui/src/main/resources/openui/catalogs/chat-ui-v1/r1.txt` | 受治理固定目录修订，后端包内静态资产 |
| 新增生成 | `ag-ui/src/main/resources/openui/chat-ui-bootstrap-v1.txt`、`catalog-manifest.json` | 精简能力引导及不可变摘要映射 |
| 保留 / 检查 | `openui/chat-ui-v1.txt`、`meeting-v1.txt` | 已接受旧输入及 inline 兼容；不覆盖其语义 |
| 新增 | `.gitattributes` | 仅生成资产 LF 策略 |

### 9.2 前端

| 操作 | 文件（相对 frontend/） | 具体职责 |
| --- | --- | --- |
| 修改 | `scripts/generate-openui-prompt.mjs` | 生成 manifest/bootstrap/r1，检查旧资产、CSS、换行与 hash 一致性 |
| 修改 | `src/components/openui/sharedCatalog.ts` | 同源组件策略、受治理目录生成，保留 legacy 提示生成路径；不得手抄 schema |
| 修改 | `src/components/openui/sharedLibrary.tsx` | 复用稳定 key、白名单 / 属性包装和安全历史占位，覆盖全部动作组件 |
| 新增 | `src/components/openui/policy.ts` | 固定AST形态、组件/动作白名单、简单结构/输入限额及用途判定；不实现求值器、通用类型推导或资源证明器 |
| 新增 | `src/components/openui/markdown.ts` | 轻量 fence AST 分类和可读静态降级；不 import OpenUI runtime |
| 新增 | `src/components/openui/capabilities.ts` | 鉴权协商、按账号 / Web 渠道缓存和失效；不产生业务授权 |
| 修改 | `src/components/openui/OpenUIReply.tsx`、`scope.ts` | 分离预览 / 结果读 / 外发资格，真正替换清旧 frame，显式版本与完整性上下文 |
| 修改 | `src/components/openui/ToolResult.tsx`、`toolResults.ts` | 本地/远程统一用途门禁、内部目录来源排除、去重/预算/取消；保持现有props和原值渲染 |
| 修改 | `src/components/ToolCardView.tsx` | 内部目录记录仅摘要或默认隐藏，不显示完整规范/详情入口、不计为业务完成；路径已与WindowedTranscript import核对 |
| 修改 | `src/components/openui/actions.ts` | 外链策略、动作结构与序列化预算；继续原 submitMessage |
| 修改 | `src/components/openui/drafts.ts` | 允许字段、格式版本、TTL / 大小、敏感草稿仅内存和兼容清理 |
| 修改 | `src/components/WindowedTranscript.tsx` | 原始预览门禁、轻量禁用回退、保持虚拟列表 / 详情 |
| 修改 | `src/components/chat/AnswerActions.tsx` | AnswerDisplay、所选完整版本判定、可读复制 |
| 修改 | `src/readmodel/threadStore.ts`、`submitMessage.ts` | 首次提交冻结 uiVersion / uiChannel；重试不重算，能力失败时普通提交继续 |
| 修改 | `src/App.tsx`、必要时 `src/auth/AuthGate.tsx` | PC/H5 能力提供、退出时清结果 / 能力缓存；复用已有草稿清理 |
| 按需生成 | `src/components/openui/official.css` | 原 scoped CSS 链；只有规范化或实际生成变化才更新，核对 portal / 字体 |

`package.json` / lockfile 不升级已有版本。轻量 Markdown 方案明确复用当前锁内的 `unified@11.0.5`、`remark-parse@11.0.0`：解析 mdast 后按 AST offset 替换活动 fence 原文区间，保留其他 Markdown，不另引入 stringify / 编译器。建议仅将这两个现有传递依赖按锁内版本声明为直接依赖，并更新 lock 根清单，不新增包版本或扩大依赖树；此项列入D09批准。遍历使用小型有界函数，无需再添加 visit 包。构建需证实其动态导入不拖入OpenUI runtime，普通聊天入口增长仍遵守验收门槛。

### 9.3 测试文件

| 操作 | 文件 | 覆盖 |
| --- | --- | --- |
| 扩展 | `frontend/tests/openuiShared.test.ts`、`openuiMeeting.test.ts` | 字段、来源、动作、旧草稿 / requestId 兼容 |
| 新增 | `frontend/tests/openuiPolicy.test.ts` | 预算、AST、函数、URL、循环、动态输入及失败隔离 |
| 新增 | `frontend/tests/fixtures/openui-fences.json` | Java / TS 共用 fence 语义 fixture；只共享测试数据 |
| 扩展 | `frontend/tests/e2e/openui-shared.spec.ts`、`openui-meeting.spec.ts` | 完整性/用途/开关/流式/远程读取/PC/H5；4KiB真实投影展示统计、内部目录零全文暴露 |
| 扩展 | 既有 `chat-redesign.spec.ts`、`chat-process-narration.spec.ts`、`chat-share.spec.ts`、审批 specs | 重写 / 复制 / 过程分类 / 分享 / choice / 审批回归 |
| 扩展 | `ag-ui/src/test/java/com/beyondzy/demo/session/OpenUiTurnTest.java` | 无能力 / 旧 inline / on-demand / 恢复 / 重复与失败 / 显式 Skill |
| 新增 | `ag-ui/src/test/java/com/beyondzy/demo/session/OpenUiCatalogTest.java` | 真实ToolBase/Harness/日志装配、context隔离、模型请求压缩、内部摘要与无审批；C1关闭新接受后的真实持久化/销毁进程或实例/重启恢复测试 |
| 扩展 | `ToolResultResolverTest`、`ReadModelStoreTest`、`ChatShareTest`、`SharedPageSecurityTest` | 原始来源、编码边界、fence、匿名零网络 |
| 扩展 | `ReadModelTestServer`、`support/ChatTestDatabase` | 新策略注入与隔离脚本场景；不连接业务 OA |

**保持的核心文件 / 机制：** SkillTurnMiddleware、VersionedSkillRepository 的权限 / pins 逻辑，ManagedMcpServer / McpBoundTool 的执行授权，HITL / ApprovalPresentationMiddleware 的决定与冻结，SessionLog / Inbox、Projection 和 read model 数据事实协议，V25 迁移及已有缓存格式。不改这些机制；如实施发现必须改变，停止对应任务、补充影响评审，不能借本方案预授权核心重构。

## 10. 分阶段实施、依赖与提交边界

本方案已附条件批准。本轮先更新文档；按审批原文“在用户确认开始开发后”，再开展P0.1、P0.2及修订后的P0.3、P0.4。P0验收通过后进入P1；不得提前开启生产按需模式或扩大灰度，P2生产发布另行审批。下列工期为相对估算：P0约4–6人日，P1约3–5人日，P2约3–5人日加审批等待；不是已承诺排期，各阶段独立测试、提交和验收。

| 任务 | 内容与交付 | 依赖 | 退出条件 / 回滚边界 |
| --- | --- | --- | --- |
| A0 | 记录附条件批准和五项修订，确认开发启动 | 本文修订 | 架构审批已记录；用户明确开始开发后进入P0，生产数据确认不作为隔离P0的前置，却仍阻止生产开放 |
| P0.1 | 锁基线、确认运行 / 迁移信息、修生成资产 LF 检查，录当前单测基线 | A0 | openui:check 在当前Windows环境通过（用户于实施中撤去Linux双平台要求）；独立小提交 |
| P0.2 | 正文来源/用途矩阵、ToolResult双门禁、可读降级及4KiB实际展示评估 | P0.1 | 截断和非最终0结果读取；旧/变体历史可读；三类fixture展示与截断统计明确，不能通过放大Read Model阈值过关 |
| P0.3 | 官方运行时+组件/动作白名单+最小语法、URL/草稿限制 | P0.2 | 危险构造求值前拒绝；会议/采购/工单保留；无通用求值器/类型推导/资源证明框架；量值待实测校准 |
| P0.4 | 服务端UI策略/协商/首请求冻结、内部工具身份及摘要/引用隔离，目录资产准备 | P0.1–3 | 形成**P0安全底座C0**；新按需接受保持关闭，不承诺C0具备完整新格式执行/恢复；UI开关不成为数据或业务授权 |
| P0验收 | 独立测试报告、三类业务及内部目录不暴露检查、代码范围审查 | P0.1–4 | 验收通过才进入P1；未通过不以新功能掩盖问题 |
| P1.1 | 新按需完整执行、真实SDK装配、once/失败/恢复及历史目录请求视图压缩 | P0验收 | 产出**兼容版本C1候选**，默认新按需接受关闭；不能仅靠format解码器称作兼容 |
| P1.2 | 在C1候选上创建真实新格式记录，挂起后停止新接受、重启并恢复；显式Skill/重写/分享/审批回归 | P1.1 | T01–T14通过；r1/hash/requestId/pins/工具配对正确、无重复业务执行，取得可复现恢复证据后C1才是正式回滚目标 |
| P1验收 | 真实模型的紧凑输出/ToolResult引用、4KiB实际展示统计及C1证据 | P1.2 | 典型场景频繁截断则先专项设计；仍不开生产按需或扩大灰度 |
| P2.1 | 真实模型语法 / 自主选择、token、性能与依赖 / 网络审计 | P1.2 | 量化报告与高危处置完整 |
| P2.2 | 隔离 MySQL 迁移核对、灰度与回滚演练；必要经授权真实工具联调 | P2.1 | 发布 / 数据 / 安全负责人放行，仅批准范围扩大 |

任务依赖：`A0/用户确认启动 → P0.1–P0.4 → P0验收 → P1.1–P1.2 → P1验收 → P2验证/另行生产审批`。阶段内按表中依赖顺序推进；生成资产和fixture准备可在P0内并行，不跳过验收。每个提交可审查和可关闭，不混入依赖升级或核心架构重构。

**C0/C1定义：** C0只保证P0安全加固和旧格式业务可用；C1具有完整新格式接受/执行/恢复代码及不可变资产，默认关闭新按需接受。C1必须用真实Harness、Inbox/SessionLog持久化及重启恢复验证，不能以mock恢复、编译或metadata解码测试代替；模型/业务工具可用隔离替身，这不等于已获真实OA写入授权。记录C1精确commit、镜像/前端资产hash、policyRevision及报告位置。生产启用任何新格式轮次前必须已有通过测试的C1；启用后正式回滚只可到已验证C1，不能退到C0/e37b2e7或删日志“清空”。实际生产部署仍受P2另行审批约束。

## 11. 测试用例与可量化验收

### 11.1 自动化矩阵

下表全部是**待执行验收**，复用既有等价覆盖，仅补差距。一个用例多次复验不重复计算成不同覆盖项。

| ID | 用例重点与复用入口 | 必须可断言的标准 |
| --- | --- | --- |
| T01 | 普通问答 / Markdown / 静态示例 / 旧客户端；OpenUiTurnTest、前端单测 | 未调用 loader；当前请求 system 与历史目录工具结果均无全文；普通页不下载 OpenUI chunk；0 额外业务请求 |
| T02 | 既有会议 Form、采购计算、工单 ToolResult E2E | 共用目录、无需业务组件注册；会议原fixture的固定数字pattern仍有效，采购`$qty+1`仍可用；输入 / 计算 / 结果原值正确，原 choice / 审批路径有效 |
| T03 | 按每 token / fence / 前向引用拆流、最终 / commentary / 中断 | 追加组件身份不变；预览 inert；非最终本地结果不可读且远程 0 请求；最终非法块无活动动作 |
| T04 | 4095/4096/4097 UTF-8 bytes、中文/emoji、预览中闭合块、完整变体；三类fixture和真实模型样本的实际正文 | 原始details.text路径parser调用数=0；详情按需分页；完整变体只读。分组报告合法UI率/截断率/实际展示率及失败次数/分母；不能扩大4096限制或自动拉全文过关，典型场景反复降级先专项设计 |
| T05 | Query/Mutation/Run、循环、Each/动态集合、`Set($s,$s+$s)`、派生标量倍增、state类型污染、巨大粘贴、深度/规模、XSS/未批准pattern/原型键 | 固定白名单外语法在Renderer前拒绝/降级，不先求值再截断；典型业务继续可用，无外发/业务执行。检查实现没有通用求值器/类型推导/资源证明框架；最坏允许样本性能实测并据报告收敛阈值 |
| T06 | SSE 断线 / reset、翻页、虚拟行卸载、换会话 / 版本 | 无串数据、重复工具或请求；追加状态保持；真正替换旧状态失效；取消旧网络 effect |
| T07 | 同轮在前/窗口外/跨用户/跨会话/跨轮/较晚来源/非最终，以及已完成load_ui_catalog；同时测旧MeetingResult | 合法业务结果返回原值；非法0数据；内部目录即使同轮在前且path合法也拒绝引用。本地、远程、旧MeetingResult一致；不因失败调用MCP |
| T08 | 空 / failed / INVALID_ARGUMENT / CREATED / VERIFIED、非法 path、巨大结果、4+引用 | 框架 completed 不冒充业务成功；原值保留；最多4来源、并发2、同key仅1请求；截断/限制有提示 |
| T09 | 所选版本复制/重写/分享/匿名；内部工具卡/详情/旧缓存、V2与旧snapshot/raw SSE/view-events及Web AG-UI出站 | 正确版本可读降级、新重写0工具；内部全文不进前端响应或重写资料/分享，旧缓存重建后仍仅摘要；cursor/事件配对不变且原恢复日志保留全文；匿名0 runtime/ToolResult/草稿 |
| T10 | 同帧多块连按、HTTP超时、回执丢失、刷新、失败、重试 | 仅1个已接受命令；重试requestId/正文/Skill/UI声明不变；不自动生成新请求；历史/重写/忙碌0外发 |
| T11 | 草稿 TTL / 总量 / 损坏 / 存储异常、退出 / 换账号 / 多标签 | 无跨用户内容，敏感字段不落 sessionStorage；配额失败不改变已确认回执或身份 |
| T12 | 显式Skill/权限撤销/原choice/新旧审批/重启，及内部加载成功失败/伪造内部metadata | pins/MCP当前检查不扩大；loader无需第二个Skill、不注册MCP、不触发业务审批、不计业务成功；模型伪造内部标记不能让业务工具跳过授权/审批；原快照不变 |
| T13 | PC/H5/旧路径、开关8种组合、客户端伪造UI声明、全部关闭/回滚 | 渠道/功能策略符合批准范围；关渲染0runtime及结果回取、关交互0外发；伪造/开启前端开关仍被原服务端数据/MCP权限拒绝；不新建业务ACL，旧客户端业务可用 |
| T14 | 资产/hash/旧prompt/兼容r1→r2/并发loader/原生压缩，以及C1停止新接受后的真实重启恢复 | 原生记录固定r1/hash/requestId/pins/调用配对；挂起后切回inline、重启仍正确续跑或按紧急开关安全Markdown，无重复业务执行；补载再丢不循环。C1须精确构建与恢复证据；C0不能替代 |
| T15 | 模型、性能、依赖、隔离MySQL、回滚 | 提供第11.3和12节证据；明确真实工具授权范围；无未处置可利用高危发布阻塞项 |

安全行为（禁止越权/外发、内部规范不暴露、非法程序不求值、原始预览禁解析）是确定门禁；资源/延迟数值按D10为实测校准候选，不能把初稿200ms等写成已获批阈值。UI限制须用浏览器网络和运行行为验证；对不支持语法直接拒绝，无须实现更通用的证明机制来让测试“通过”。

### 11.2 执行入口与准备

以下命令供后续实施使用，**本次未执行其中的测试与构建**。项目根目录使用 PowerShell；前端命令 cwd=frontend，Maven cwd=ag-ui。

```powershell
# frontend
npm run openui:check
npm test
npm run build
npx playwright test --config playwright.openui.config.ts --reporter=line
npx playwright test --config playwright.approval.config.ts --reporter=line

# ag-ui：浏览器脚本后端需要预编译类及 test-classpath.txt
mvn -q test-compile dependency:build-classpath '-Dmdep.outputFile=target/test-classpath.txt' '-Dmdep.includeScope=test'
mvn -q '-Dtest=OpenUiTurnTest,OpenUiCatalogTest,ToolResultResolverTest,ReadModelStoreTest,ChatShareTest,SharedPageSecurityTest,ChatSessionsSkillWiringTest,SkillApprovalVersionTest,ApprovalPresentationTest,McpApprovalDisplayTest,McpApprovalPolicyTest,MeetingApprovalSummaryTest,HitlIntegrationTest' test
```

以上 OpenUiCatalogTest 是拟新增测试，批准实施后才存在。先跑相关回归，再按受影响公共接口执行必要完整 JUnit。测试应明确 skipped / failures，不能只看命令 exit code。Playwright 继续隔离 18089/15175、18091/15179，reuseExistingServer=false；不得复用旧业务服务或调用真实 OA。避免两套 E2E 同时修改同一测试产物目录造成证据丢失。

依赖安装前在 CI / 构建环境设置 `OPENUI_TELEMETRY_DISABLED=1` 或 `DO_NOT_TRACK=1`，安装包 postinstall 已证实存在该开关；运行时仍 `publishObservability=false`。当前 lockfile 重新 `npm audit --json`，报告运行时 / 开发期 / 可达路径和修复版本；不执行无评审的 audit fix --force。MIT 等许可、字体、CSS 外链、Portal 和全部非宿主网络请求需留证。

### 11.3 模型、token 与性能实验

**真实模型测试集建议至少 60 条，固定实际部署模型版本、参数、输入和评判标准。** 普通/代码/解释20条（含同会话前轮已加载目录）、适宜UI20条（至少会议/采购/工单/通用只读各5）、显式Skill10条、失败/恢复10条。脚本模型只证明链路，真实模型无业务工具用于语法和自主选择；真实OA查询/写入另获对应环境授权，不能用虚构记录宣称业务核验。

| 指标 | 建议验收门槛 | 测量方式 |
| --- | --- | --- |
| 普通问答目录成本 | 目录全文注入0、loader调用0；新增bootstrap+schema token ≤原全文目录10% | 部署模型 tokenizer / 请求统计，计入工具schema与历史结果；不按字节估算 |
| 普通任务 token 总量 | 同测试集额外 UI 指导 token 较 inline 基线降低≥80% | 总量包括多轮历史；报告缓存/未缓存token，不混计 |
| 适宜UI成功 | 20条中至少18条无需重试生成可解析合法UI；其余可读Markdown且无业务重复调用 | 这是选定UI场景验收，不要求所有用户问题输出UI |
| 4KiB实际展示影响 | 将生成合法与真正展示分开；每类业务有正文bytes、details.text、合法UI/截断/实际展示率及原因 | 先用P0.2真实投影fixture建立基线，P1在模型样本上复测。紧凑输出和ToolResult引用优先；典型场景反复截断提交有界全文专项设计，不提高Read Model限制 |
| 非适宜场景 | 20条全部无目录读取；代码示例误激活=0 | 失败样本回到提示/工具描述修正，禁止强制SOP刷指标 |
| 工具加载次数 | 正常每执行至多1次全文；并发重复仅1份；恢复补载单独计数 | 记录callId / hash计数，故障不提升maxIters |
| 普通Markdown首文本p50/p95 | 同环境对照退化≤10% | 各≥100轮受控同输入测量；真实模型网络波动另报，不与本地脚本混比 |
| UI首见 / loader延迟 | 记录p50/p95和一次额外工具往返；需负责人接受相对inline的实测代价 | 冷缓存≥30次、热缓存≥100次；不预设“按需必更快” |
| 客户端解析 | 正常预算样本p95≤16ms；滚动可交互，无持续>50ms长任务 | 固定设备、浏览器、节流、内容规模，最大恶意样本另按T05 |
| 结果读取 | 同源去重、并发≤2、不同来源≤4、结果缓存≤2MiB | 浏览器网络/内存，滚动反复挂载复验 |
| 构建分块 | 普通聊天无UI运行时下载；主入口gzip增长≤5%，UI chunk不高于重建基线+5% | 与相同构建配置重建的基线比较；历史331kB/2.07MB不可当本次基线 |

D10已批准验收方向；本表性能/资源值仍是实验候选，最终阈值以同环境实测报告为准，不是已达到的结果。若样本不足、噪声过大或预算不合适，提交脱敏统计与调整理由，不能只报通过率；不以放宽既有Read Model/权限边界换取达标。4KiB展示统计应涵盖失败样本，不能只统计成功解析的小块。

### 11.4 验收报告模板

```text
构建与环境：commit / lock hash / artifact hash / policyRevision / catalog hash
自动化：命令、运行日期、用例数、passed / failed / skipped、报告位置
T01–T15：对应测试ID / 证据 / 已跑或未跑 / 遗留阻塞项
模型：脚本或真实、model/version、样本数、有效分母、失败分类
业务：未连接 / 授权只读 / 授权写入，具体环境与清理记录
token：bootstrap/schema/catalog/history/total、缓存语义、基线对照
展示：按业务/Skill/PC-H5的正文UTF-8 bytes、合法UI率/截断率/实际展示率、次数/分母、降级原因和是否触发专项设计
性能：设备、冷/热、p50/p95、样本数、chunk / 请求 / 内存
安全：最小子集代码范围、零外发/内部目录零全文暴露、依赖风险、数据政策批准、许可与遥测
数据库：目标库脱敏标识、当前迁移、隔离MySQL结果；H2另列
回滚：C0/C1精确commit/镜像与资源hash、C1停止新接受后的真实持久化/重启恢复证据、耗时、旧历史/审批检查
结论：可灰度范围、阻塞 / 豁免及批准人；不得把未测填“通过”
```

## 12. 风险、灰度发布与回滚

### 12.1 风险登记

| 风险 | 等级 | 应对与发布门禁 |
| --- | --- | --- |
| 模型DSL经图片 / Markdown / action泄露数据或误导审批 | 高 | D/G组件、动作入口、CSP/网络证据；UI无业务写入口，原审批保留 |
| 本地 / 远程ToolResult用途不一致或历史敏感数据暴露 | 高 | 双门禁、用户隔离；历史/最小数据语义签字；未批准不扩大 |
| 求值/regex/动态集合阻塞主线程，安全实现反而膨胀 | 高 | 官方运行时、固定白名单/最小形态、输入/结构直接限额；Each和派生增长链拒绝；不建通用求值/类型/资源证明框架；实测不达标收紧或阻塞 |
| 新on-demand metadata回滚到仅有安全加固的版本无法恢复 | 高 | 区分C0安全底座与C1完整兼容；新格式启用前C1必须通过真实恢复，之后正式目标只用已验证C1；禁删Inbox |
| 合法UI因4KiB正文截断频繁降级 | 中/高，待实测 | 分业务报告实际展示率；优先紧凑输出/ToolResult；频繁失败提交有界全文专项设计，不擅自改Read Model限制 |
| 内部目录被卡片/详情/ToolResult误当业务结果 | 高 | 服务端展示投影仅摘要并重建旧缓存，本地/远程引用双拒绝；无MCP/业务审批，保留恢复所需原日志 |
| 所谓按需仍带历史全文，节省token不成立 | 中 | 模型请求视图精确压缩、日志不变；多轮实测含工具schema |
| 截断回答、变体或旧草稿串状态 | 高 | 显式完整性/版本契约，真正替换失效、账号清缓存、T04/T06/T11 |
| strict策略使旧资源组件 / 流式交互变化 | 中 | 安全占位、完整兼容矩阵、已知3场景回归、明确审批取舍 |
| 当前构建检查失败及依赖告警 | 中/高视可利用性 | P0修换行、P2重审；不升级全库掩盖风险，不引用历史通过 |
| V25缺失或本地后端旧版本 | 高部署风险 | 只读核对实际版本，隔离MySQL验证，再由批准的迁移流程应用；本轮不操作业务库 |
| PC/H5由前端声明可伪装 | 中产品风险 | 不作为授权；用户白名单为服务端上限，强终端隔离另评审 |

### 12.2 发布顺序与扩大条件

1. **发布前：** 确认实际运行commit、read-model-v2与legacy路径，目标MySQL既有V20–V25适用状态。V25是基线审批字段，不新增迁移；不能从“OpenUI本轮不建表”推出“部署无需迁移”。缺迁移阻止包含其访问的新后端上线。
2. **C0/C1准备：** P0产出安全底座C0；P0验收后P1完成新格式执行/恢复的C1，默认关闭新按需接受。C1真实恢复测试完成并固定构建证据后，才可申请生产新格式启用。仅有解码器/目录资产不算C1；本审批不授权生产部署或扩大灰度。
3. **内部PC白名单：** 至少5名批准测试用户，运行T01–T15代表场景，累计≥100轮且观察1个工作日；不增加未经授权的OA写入。H5仅批准人员单独验证。
4. **扩大：** 若无安全越界、重复业务执行、恢复失败或数据异常，再按批准用户名单扩大；用配置用户列表即可，首期不建设分流服务。若名单量级确需百分比，另加简单稳定哈希并测试重试一致性，不以此为首期依赖。
5. **发布门禁：** 阻塞缺陷0；已知可利用高危0或有正式安全豁免；自动化无未解释失败/跳过；数据政策、依赖、性能、真实模型和回滚有可复现证据。H5是否扩大单独批准。

### 12.3 回滚操作与观察

| 故障 | 操作 | 保留行为 |
| --- | --- | --- |
| 目录 / 模型质量问题 | 停止新on-demand接受，generation关闭或切已批准inline；不重提业务 | 旧业务/审批继续；已有安全UI可独立展示 |
| 动作问题 | interaction关闭；open-url继续关闭 | 只读UI和原工具记录可用；原choice/approval不受影响 |
| 解析 / UI性能或资源问题 | render关闭，前端走轻量静态降级；取消ToolResult读取 | 可读Markdown、原分块详情；不下载UI runtime |
| 全部UI能力紧急退出 | 三项均关，服务端收紧恢复轮次UI指导 | SessionLog / Inbox / Skill / MCP / HITL事实和原请求不变 |
| 尚未启用新格式时的代码回滚 | 可按旧格式兼容性评估回到C0/既有受验证版本 | 仅适用尚无新格式轮次的阶段，不能据此推断未来也兼容 |
| 启用新格式后的代码回滚 | 仅回退经过真实恢复测试的C1及匹配前端，保留r1/format1/完整执行恢复代码；先关闭新按需接受 | 依据C1报告恢复挂起轮次；不得回到C0或仅解码版本，不回滚数据库、不删日志 |

执行顺序：记录故障和policyRevision → 停止新按需接受/必要时收紧紧急总开关 → 能力刷新 → 验证普通问答/待恢复新格式轮次/旧历史/原审批 → 必要时回滚已验证C1 → 记录证据。C1验证至少覆盖：目录调用前挂起、目录已提交后业务审批挂起、重复requestId、切回inline再重启、目录缺失及紧急总开关关闭；使用真实日志与Harness恢复，不以mock证明。10分钟恢复等仍为待实测运维目标，P2生产发布须另批。关闭开关不能收回已下载数据，数据授权始终由原后端控制。

不新增 OpenUI 数据库表，故本轮没有数据库逆迁移。既有V25不随UI回滚删除；代码回滚版本必须兼容已存在列及审批缓存，日志仍由原机制派生读取，不能为回滚改历史业务成功状态。

### 12.4 可观测性

沿用现有日志 / Langfuse或部署指标的授权边界，首期输出去敏计数：能力模式、catalog hash/revision、loader成功/重复/失败、fallback reason、语法 / 预算错误类别、结果回取次数/尺寸、冷暖加载与解析耗时。日志不含业务正文、DSL、Form值、工具完整结果、手机号或凭证，不新增第三方埋点；已有追踪是否采集正文需在部署审计中单独核对，不能宣称OpenUI开关已关闭所有现有追踪。

## 13. 架构审批结论与实施条件

2026-12-08，用户在本会话提供《OpenUI技术实施方案架构审批结果》，结论为**附条件批准**：总体架构、技术选型和原位完善路线通过，认可内部只读load_ui_catalog实现自主按需加载。以下记录正式审批，不再把全部决策列为待批；独立技术审查历史另列第13.1节。方案条件纳入文档不等于实现或验收条件已达成。

| 决策ID | 正式审批状态 | 生效范围、理由与未释放条件 |
| --- | --- | --- |
| D01 | **批准** | 平台ToolBase、onModelCall有限过滤和目录请求视图压缩；兼容显式Skill。接受额外一次往返；内部目录不成为业务结果/审批/MCP工具 |
| D02 | **落实回滚修订后批准** | §10/§12已将C拆为C0/C1。实施须交付完整C1并通过真实恢复测试；仅有解码/静态资产不足，新格式启用前不得省略该条件 |
| D03 | **批准** | 流式纯展示预览；结果读取/外发待最终完成，不能靠只读按钮提前授权 |
| D04 | **按最小子集和低复杂度原则收敛后批准** | §6.2已撤去通用拓扑资源估算等实现要求，采用官方运行时、固定AST形态/白名单及直接限额；保留会议/采购/工单，无法安全支持直接降级。P0仍须验收代码复杂度与安全行为 |
| D05 | **批准** | 模型外链动作默认关闭；以后扩大域名/动作范围另审，不新增日常确认步骤 |
| D06 | **保留现有历史授权，不扩大权限** | §7.2沿用现有历史业务结果可读语义；内部目录排除。生产数据开放须数据治理负责人确认；投影/撤回历史授权专项未因此自动获批 |
| D07 | **批准** | 有界普通字段草稿、敏感字段仅内存；TTL/资源具体值仍按实测校准，不建新存储 |
| D08 | **批准** | PC优先、H5独立、新安装关闭及批准范围内配置；不把UI灰度名单当业务权限。生产模式/灰度不得提前启用扩大 |
| D09 | **批准** | 新重写Markdown、旧UI变体只读、可读复制；沿用锁内依赖/同版本直接声明，不擅自升级 |
| D10 | **批准验收方向** | §11/§12为执行框架；性能/资源阈值以实测报告为准，历史通过记录不替代验收。P2生产发布仍须另行审批 |

开发阶段权限以第13.2节为准，生产数据、发布和真实业务写入各有独立的既有授权条件；不能将某项设计批准解释为全部生产开放。

### 13.1 独立技术评审记录

以下保留**附条件审批前的初稿评审历史**。其R4原建议已由最新审批要求下的最小语法拒绝方案替代，不再要求实现拓扑饱和资源证明；以当前§6.2/第13.2节为准。本轮未声称重新开展独立技术评审。

2026-12-08，独立架构技术评审Agent在独立执行上下文中读取本方案、附件V1.1、固定HEAD源码、安装包源码映射及SDK字节码，完成初审、修订后复核与最终确认；未修改业务代码，未运行功能测试、真实模型、OA或数据库操作。

| 评审项 | 初审意见 | 文档修订与最终复核 |
| --- | --- | --- |
| R1：高，本地Set执行前控制 | SDK先evaluate再store.set，事后回调不能保证动态预算 | §6.2限定静态可检查的最小Set子集、全部写入点隔离；保留采购qty+1；T05先于Renderer拒绝危险表达式；方案问题关闭，实现待验收 |
| R2：中，会议pattern兼容 | 全禁pattern会拒绝现有meeting.openui:8 | §6.1保留精确固定规则白名单与输入上限，T02/T05覆盖；无需修改现有fixture；方案问题关闭 |
| R3：中，目录revision与Renderer版本 | 仅保留r1文件不能保证历史组件语义 | §4.2限定兼容revision；破坏性schema另批ui_version及历史选择方案；T14覆盖；方案问题关闭 |
| R4：标量/引用DAG预算 | 小AST无环也可指数展开，不能仅计组件数 | 初稿曾采用拓扑饱和估计并经技术复核；本次正式审批要求降复杂度，现改为直接拒绝派生增长链/动态集合，T05保持攻击样本覆盖，不实施通用资源证明 |
| R5：所有表单setter | TextArea/Select等不能误当无需包装的A组件 | §6.1全部表单组标G，§6.2在公开setter前限制；最终复核确认落实 |
| 补充验收 | 原生compaction/eviction可能挤出目录；旧MeetingResult也有本地读取路径 | §4.5与T14增加原生压缩及补载再丢失降级；共享包装和T07覆盖旧MeetingResult |

初稿最终独立复核结论：**方案层面未见新的阻塞项，可提交架构负责人正式审批。** 该历史结论不证明实现、安全、性能和恢复测试通过；随后正式审批为第13.2节的附条件批准，不将旧技术结论表述为本轮修订已验收。

### 13.2 本次正式审批意见、修订映射与阶段授权

来源：用户在本会话直接提供的《OpenUI技术实施方案架构审批结果》，2026-12-08；优先于初稿中的待批状态和独立技术建议。未另外创建审批入口或发送外部消息。

| 必须落实的架构修订 | 已纳入的设计位置 | 后续实施验收与当前状态 |
| --- | --- | --- |
| 1. 收敛安全治理复杂度；官方运行时/组件白名单/最小安全子集，不自研通用求值/类型/资源证明框架 | §3.1、§6.2–6.3、文件清单、P0.3 | T02/T05保留典型业务并拒绝危险语法；检查新增代码和规则范围。文档已改，实现/测试未开展 |
| 2. 评估4KiB截断对实际展示成功率的影响，紧凑输出与ToolResult优先，不改Read Model限制 | §5.4、P0.2/P1验收、T04及§11.3报告指标 | 分业务/Skill/PC-H5报告合法UI率、截断率、实际展示率与分母；典型场景频繁降级提交有界完整正文专项。尚无本轮实测数据 |
| 3. load_ui_catalog是内部平台能力，必要执行日志保留，前端不展示全文、ToolResult不得引用、不进业务审批/MCP | §4.4–4.5、§7.1、文件清单、P0.4与T07/T09/T12 | 后端展示/详情仅摘要，重建旧缓存；本地/远程/旧MeetingResult拒绝内部来源；无业务审批/注册。文档已明确，代码未改 |
| 4. C0安全底座与C1完整新格式执行恢复分开，正式回滚目标必须经过真实恢复测试 | §4.6、§10、T14及§12 | C1默认停止新按需接受，以真实Harness/持久化日志/重启恢复验证并固定构建证据；新格式启用后C0不能作正式目标。C0/C1均尚未开发或验收 |
| 5. UI开关、服务端数据授权、业务工具权限各司其职，不新建业务权限体系 | §7.2、§8.2、P0.4与T13 | 客户端伪造能力不能绕过原API/MCP权限，UI动作不代审批，不建ACL表/服务。生产数据开放仍待数据治理负责人确认 |

**阶段授权原意与执行边界：**

- 审批原文：“在用户确认开始开发后，可开展P0.1、P0.2，并按照上述修订开展P0.3、P0.4。”本轮按“纳入实施文档，更新受影响章节与任务验收标准即可”完成文档更新，开发启动确认仍保留；未自行进入业务代码修改。
- P0须独立测试、提交和验收；通过后进入P1。P1仍不得提前开启生产按需模式或扩大灰度；C1完整恢复能力不能由C0替代。
- P2生产发布另行审批，生产数据开放须经数据治理负责人确认；未经授权不执行真实业务写入。
- 保持原Renderer/组件库/审批/ToolResult以及Harness、Skills、MCP、SessionLog、Read Model、HITL核心架构，不重复建设或核心重构；不新增无需求抽象层、数据库表或独立运行服务，不擅自升级依赖。

本次仅完成上述文档修订及一致性核对；没有实施P0/P1/P2，没有运行功能/性能/恢复测试，也没有迁移、提交、推送或部署。初稿已执行的有限检查仍见第1.2节，不能计作本次开发验收。

## 14. 证据索引与参考边界

以下项目源码均固定在 `e37b2e710ace9b66bafa22dc2afac9f66fb774a7`；本地已读取对应文件，链接供异地评审定位。

- [OpenUiTurnMiddleware](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/ag-ui/src/main/java/com/beyondzy/demo/config/chat/OpenUiTurnMiddleware.java)：版本、完整prompt、轮次恢复与system注入。
- [ChatSessions](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/ag-ui/src/main/java/com/beyondzy/demo/session/ChatSessions.java#L212)：Toolkit/Harness装配、本地权限、submit及turnUiMetadata。
- [SkillTurnMiddleware](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/ag-ui/src/main/java/com/beyondzy/demo/config/skill/SkillTurnMiddleware.java)：快照、当前授权与显式Skill独占过滤。
- [WindowedTranscript](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/frontend/src/components/WindowedTranscript.tsx#L153)、[ReadModelStore](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/ag-ui/src/main/java/com/beyondzy/demo/readmodel/ReadModelStore.java#L149)：正文分支、详情门槛与分块。
- [OpenUI模块](https://github.com/BeyondzychenProton/agent-demo/tree/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/frontend/src/components/openui)：OpenUIReply、sharedCatalog/sharedLibrary、actions、drafts、ToolResult、scope及runtime。
- [threadStore](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/frontend/src/readmodel/threadStore.ts#L130)、[submitMessage](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/frontend/src/readmodel/submitMessage.ts)：同步锁、能力固定与原请求重试。
- [ToolResultResolver](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/ag-ui/src/main/java/com/beyondzy/demo/readmodel/ToolResultResolver.java)、[ReadModelController](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/ag-ui/src/main/java/com/beyondzy/demo/web/readmodel/ReadModelController.java#L85)：结果权限 / 来源及鉴权端点。
- [AnswerActions](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/frontend/src/components/chat/AnswerActions.tsx)、[AnswerActionServiceImpl](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/ag-ui/src/main/java/com/beyondzy/demo/service/chat/impl/AnswerActionServiceImpl.java#L134)、[ChatShareServiceImpl](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/ag-ui/src/main/java/com/beyondzy/demo/service/chat/impl/ChatShareServiceImpl.java#L116)：变体 / 复制 / 零工具重写 / 静态分享。
- [生成脚本](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/frontend/scripts/generate-openui-prompt.mjs)、[package.json](https://github.com/BeyondzychenProton/agent-demo/blob/e37b2e710ace9b66bafa22dc2afac9f66fb774a7/frontend/package.json)：同源schema、CSS与prebuild检查。
- AgentScope实际API：本机 `C:/Users/shanH/.m2/repository/io/agentscope/agentscope-core/2.1.0-BETA1/agentscope-core-2.1.0-BETA1-sources.jar`；源包内 `io/agentscope/core/middleware/{MiddlewareBase,ModelCallInput}.java`、`tool/{Toolkit,ToolBase,ToolCallParam}.java`；不把2.0.4参考技能文档当此版本签名证据。
- OpenUI实际包证据：`frontend/node_modules/@openuidev/lang-core/dist/index.d.mts`（ParseResult、tokenize/split/parseExpression、AST、ACTION_STEPS）、`index.mjs.map` 中 parser/builtins.ts 与 runtime/evaluator.ts；react-ui实际 `$defs` 及库枚举；这些不是仓库业务文件，版本由lockfile固定。
- [QwenPaw PR #8248](https://github.com/agentscope-ai/QwenPaw/pull/8248) 与[固定插件middleware](https://raw.githubusercontent.com/agentscope-ai/QwenPaw/a1a7db5635d56afc577d30f65af0785aefa543cb/plugins/bundle/qwenpaw-openui/plugin.py)：只借鉴受能力声明限制的低侵入注入；该参考仍全文注入，不能作为按需已实现的证据。
- [Kortix Generative UI](https://kortix.com/docs/sdk/genui)：2026-12-08读取，借鉴目录渐进披露；其版本/围栏/技能过滤与本项目不同，不安装其SDK。

文件和接口为按第13.2节批准边界实施的计划，尚未编码；资源/性能量值待实测校准。当前正式状态为附条件批准，开发启动及阶段门禁仍有效；本轮仅更新此文档，不提交代码、不推送、不迁移、不部署。

## 15. 本轮实际实施记录（2026-12-08）

用户已明确授权执行P0.1–P0.4，P0验收后继续P1；只在本地实施、隔离验证并分阶段提交，不推送、不部署、不操作业务数据库或真实OA。第1–14节中的“尚未实施”保留为审批时历史，以本节记录当前事实。

### P0.1：基线与生成资产

- 分支`cursor/Generative-UI-Engine`，起始HEAD `e37b2e710ace9b66bafa22dc2afac9f66fb774a7`，已跟踪文件初始无差异。已有未跟踪目录/数据/临时文件保留且不提交；本实施文档纳入提交。
- 先实际复现`openui:check`失败。新增仅作用于OpenUI生成资产的`.gitattributes`，生成和比较均明确UTF-8/LF，兼容历史CRLF检出。重新生成后三份资产内容与索引一致，无全库换行重写。
- Windows：`openui:prompt`、`openui:check`、`npm test`（71/71，失败0，跳过0）、`npm run build`通过。本轮日志`frontend/openui-p01-baseline-unit.log`、`frontend/openui-p01-build.log`（本地产物，不提交）。OpenUI构建块2,074.12 kB/gzip594.85 kB，保留大块警告。
- WSL Ubuntu存在，但无Linux Node；完整Linux生成检查未测，不能宣称双平台通过。LF策略和CRLF等价比较已落地，用户随后明确不要求Linux双平台验证，因此不再列为本轮验收或发布门禁。
- 未发现8080/8081/5173/18089/15175监听；不据此断言所有业务服务均停止。未连接业务MySQL，V25生产状态未核验，不应用任何业务迁移。

- P0.1定向JUnit实际11/11通过，失败0、跳过0（OpenUiTurnTest 3、ToolResultResolverTest 3、ReadModelStoreTest 3、ChatShareTest 2）；日志`ag-ui/openui-p01-backend.log`。提交前使用precommit-java-conventions检查本轮diff；P0.1无Java改动。

### P0.2：正文、用途与可读降级

- 新增轻量AnswerDisplay契约，原始details.text预览直接纯文本，不创建OpenUI parser；完整COMPLETED变体独立full，只读且仍绑定原回答资格。过程/中断/用途未知不挂载UI，流式安全预览inert，结果在最终完成后读取。
- ToolResult与旧MeetingResult本地/远程采用同一最终/完整用途条件，并提前拒绝内部目录来源；宿主认证、原始answerId与原提交锁保持。顶层fence使用Markdown AST，复制所选完整版本做可读降级；分享CommonMark采用相同顶层语义和通用文案。仅声明锁内已有unified11.0.5/remark-parse11.0.0为直接依赖，没有安装或升级依赖树。
- 本轮单测73/73通过；JUnit10/10通过（ReadModelStore4、ToolResultResolver3、ChatShare3），无失败/跳过。TypeScript及生产构建通过。E2E首轮32项中30通过、2失败，原因分别为inert从可访问性树移除流式控件和过程正文默认折叠；修正为DOM身份/门禁断言后，定向6项中5通过，再修正已加载的旧测试断言并复验2/2通过。新增完整变体与可读复制也通过；合计33个不同用例通过，不叠加复跑次数。
- 真实ReadModelStore投影→浏览器PC/H5实测：会议1947 bytes、采购179 bytes、工单122 bytes；每个场景每个渠道各1个主动UI回答。每渠道三类业务合法UI3/3、截断0/3、展示3/3；每场景每渠道1/1、0/1、1/1。显式Skill组本阶段无样本，不能推断其展示率。
- Unicode边界每渠道各3个样本：4095/4096均展示，4097产生details.text且0活动块/0结果读取；边界合法3/3、截断1/3、展示2/3，属于预期安全降级。未修改4096-byte/1024-code-point限制，不自动拼接详情页。
- 证据：`frontend/openui-p02-{unit,e2e,retest,final,build}.log`、`ag-ui/openui-p02-backend-final.log`、`ag-ui/target/openui-projection.json`及Playwright附件。测试只用隔离H2/受控模型工具，无真实业务操作。提交前检查Java diff仅涉及静态分享与隔离测试，无数据库访问变更。

### P0.3：固定安全子集与资源边界

- 官方tokenize/split/parseExpression仅用于固定准入检查，求值/状态/渲染仍全部交官方运行时。policy约150行：固定组件/动作名单、标量字面量与简单数值形态、直接限额和有界引用遍历。拒绝未使用声明中的危险表达式、Each/派生标量链/动态索引/原型键/任意pattern；没有自研求值器、类型推导、符号执行或资源证明。流式更新合并到requestAnimationFrame，最终非法块清空旧活动frame。
- 白名单外资源组件变静态占位，父组件直接消费的image/URL属性也清理；内部Markdown禁图片/链接外发。EditableTable无典型编辑需求，本轮降级为有界只读文本；其余官方组件原位复用。输入在官方setter前限制，所有表单命名与$state分离，固定数字pattern保留。模型OpenUrl默认拒绝，不新增确认步骤。
- 动作在JSON序列化前检查纯JSON、循环/深度/字段预算，再检查8000字符/32KiB。ToolResult同回答4来源/2并发、promise去重、有界流读取、5分钟缓存及会话/账号切换取消；不自动重试业务。
- 草稿格式2只存source长度/非授权用途摘要、允许的普通规划字段和提交收据，敏感/未列入字段仅内存，不落完整DSL/结果/$state。内存80条、单草稿32KiB、sessionStorage40条/1MiB、24小时TTL；旧全量格式丢弃，存储失败不影响身份/HTTP回执。摘要只用于状态身份，不作为授权。
- 本轮单测79/79通过，无失败/跳过；TypeScript/构建通过。OpenUI浏览器24个不同用例通过（全量首轮23/24、资源占位修复后安全/流式3/3复验）；另外2/2来源并发及敏感草稿复验通过。此前初次包装导致React change失效，已定位为capture写值影响value tracker，改用change capture且仅修改越界值，原生提交和草稿已恢复。
- 浏览器捕获全部非宿主请求发现既有页面Google Fonts请求；该路径来自原页面字体，新增模型资源/Markdown/动作未新增非宿主目的地。测试记录字体基线并校验UI增量为0；不把它描述为整个应用零外网。生产网络/字体政策留在发布门禁，未擅自修改全局字体。
- 证据：`frontend/openui-p03-{unit-final,final,security,last,build}.log`。准入检查100次、1803-byte/100文字组件样本输出p50/p95于unit-final日志；仅为固定语法检查耗时，不冒充完整Renderer或首屏性能。预算按本机三类样本保留，生产容量/设备验收仍需独立证据。新目录schema由官方extend/remove生成且验证引用闭包，旧inline资产不覆盖。

### P0.4与P0验收：安全底座C0

- 服务端OpenUiPolicy与鉴权能力API，生成/渲染/交互、PC/H5和用户投放分别控制；新安装默认全部关闭，新按需接受在C0不提供。首次请求冻结ui_version/ui_channel，同requestId复用已接受metadata；原数据授权、Skill pins、MCP/HITL均保持。
- 前端协商失败默认纯文字，30秒可见刷新及focus刷新；关闭渲染不加载OpenUIReply或读取结果，关闭交互保留阅读。退出/账号变化清UI草稿、结果、能力、窗口缓存与待提交缓存，原业务事实不变。
- 内部目录精确保留工具名load_ui_catalog：源日志保留，ThreadView/V2卡片与详情、旧snapshot/raw SSE/view-events及Web AG-UI副本仅摘要，ToolResult本地/远程/旧MeetingResult拒绝引用。派生格式提升ChatItems6/DisplayView5；已用真实持久化旧不安全缓存→关闭实例→新实例重建测试验证，无删除源日志。内部加载不计入前端业务工具计数。
- 重写资料跳过真实内部工具结果，工具列表仍为空；新输出活动fence转Markdown提示，旧完整UI变体继续只读。Java/TS共用fence fixture覆盖倾斜/未闭合/嵌套示例。新增r1/manifest/bootstrap由官方schema生成，去除上游不支持语法指导；旧inline资产内容未覆盖。C0尚无loader完整执行，不能用于新格式启用后回滚。
- 当前Windows资产检查、TypeScript、生产构建、前端81/81通过，无失败/跳过。JUnit共75个不同用例通过（本轮acceptance/retest/final/cache分组，重复不累计），涵盖显式Skill/撤权/审批恢复、原choice、HITL、分享/重写、来源/原生AG-UI和旧缓存。首次扩大回归6个Skill审批参数用例因旧Mockito未stub approvalDisplay超时；补为真实默认Settings后9/9复验，未修改审批生产逻辑。新SSE测试曾错误序列化ServerSentEvent对象，已改验实际data帧，复验通过。
- 浏览器66个不同用例通过：原有及新增OpenUI/聊天36、8开关组合+冻结重试9、审批/管理/主题21。关闭渲染的4个组合最初精确文本断言失败，改核对含外围正文的降级文字后8/8通过；runtime请求仍为0。P0.2三类业务的PC/H5展示与4KiB统计保持通过。
- 构建对比同机P0.1：入口gzip102.20→103.38kB（约+1.15%），UI gzip594.85→597.67kB（约+0.47%）。保留大块警告；这不是首屏延迟实测。生产外部字体/依赖/模型和MySQL门禁仍在后续隔离验证及发布准备中，不提前开放。
- P0按批准条件技术验收通过，继续P1，无新增业务表/权限/服务或依赖升级。源码/资产/本轮Java diff检查已完成；本地C0提交和构建身份在后续交付索引固定，P2不获授权。

### P1.1：按需执行候选（尚未授予正式C1回滚身份）

- C0固定为`171bff0`；本地构建JAR SHA256 `A39CAA1D99231FB306D8839D0B0246702CE2CE65878A2417BDF3D49F8F60DBCA`，前端ZIP SHA256 `A0AD6F82D6FFCF9E5A303F83A9BC651539C2F9AB37A6F8E050E8DD2EF0909557`，存于`C:/Users/shanH/.codex/tmp/openui-delivery-20261208/c0/`，未上传或部署。含现有本地构建配置，仅用于本地验收，不作为公开下载包。
- 新load_ui_catalog为固定ToolBase，无参/只读/并发安全，build前注册并检查名称冲突，精确本地ALLOW且callAsync再次核对RuntimeContext与接受策略；非MCP/非Skill。generation-mode默认inline，已接受on-demand的执行不依赖当前接受模式；紧急generation-enabled仍可收紧。
- 接受时固定format1/r1/hash/bootstrap，manifest与内容按UTF-8/LF校验。当前不可变r1 SHA256 `24c794590afeed65a164bea1b9f9a382e635c7e264678798600405f63037ac77`。目录或bootstrap不可用安全Markdown，不接受任意资源路径/版本。新请求不再保存全文chat_ui_prompt；旧inline prompt仍按原文恢复。
- onModelCall仅过滤本工具schema；按真实平台注册调用ID、当前轮次提交结果和摘要识别目录，旧轮次结果只在请求副本压为短收据，混合业务结果/ID/次序/选项不改。原SessionLog保留全文。当前请求最多保留一份完整目录，正常全文一次；恢复/压缩丢失最多补载一次，再丢失关闭本执行UI指导，不提高maxIters、不开放filesystem工具。
- 本轮真实Harness/Inbox/SessionLog与隔离H2：定向16/16通过（OpenUiCatalog4、OpenUiPolicy4、OpenUiTurn3、SkillWiring2、ToolResultResolver3），无失败/跳过。覆盖普通问答零全文、一次自主加载、下轮历史压缩、并发两调用仅一份全文、非声明/旧inline隐藏schema、内部零业务审批、真实Web副本摘要及保留源日志、名称冲突拒绝。原装配测试因精确本地允许集新增内部工具而失败，已更新断言并保持无MCP wildcard。
- 证据`ag-ui/openui-p11-{catalog,final,wiring}.log`与Surefire。当前只是C1候选，下一步P1.2必须关闭实例、切回inline、用固定新格式记录真正恢复，以及原生压缩/缺失资产/紧急开关验证；未以本阶段编译或解码测试宣称正式回滚目标成立。


### P1.2：真实恢复与兼容目录验收

- 在已接受on-demand的真实FS Inbox/SessionLog关闭ChatSessions实例后，用全新模型和会话实例、当前接受模式inline恢复：目录前choice挂起、目录后业务审批挂起、同requestId复用固定metadata、generation紧急关闭前/后均通过。H2恢复测试10/10，无失败/跳过；源日志保留在报告记录的临时工作区，未靠删日志或仅解码宣称恢复。
- 实际安装SDK的CompactionMiddleware触发一次真实摘要，ToolResultEvictionMiddleware低阈值触发目录丢失，允许补载一次后再丢失安全Markdown；不开放filesystem工具、不调整生产压缩限额。另覆盖缺失资产、hash损坏、兼容新revision，以及旧r1真实持久化/关闭/当前manifest下恢复。r1保持原SHA，r2/r3仅纠正模型指令、示例和参数说明，不修改组件语义/安全准入。当前r3 SHA256 `0b488c4c3c6e975d339412f6172567482a7683e580c3979db959c7a22a4109ef`，manifest同时保留r1/r2。
- 显式SelectedChatSkill通过真实VersionedSkillRepository固定内容后自主加载目录，无业务审批、内容hash不变。P1关键组36个用例通过；扩大到全量JUnit224例：首次221通过、3个显式MySQL环境条件跳过，随后在3个新建隔离库将这3例补跑3/3通过，最终224个不同用例全部通过，无未解释失败/跳过。既有撤权、Skill pins、原choice/HITL、原MCP权限、分享和重写均纳入回归。
- 仅本机13389/独立数据目录启动MySQL8.0.45，V2–V25共24个现有迁移顺序成功；真实Mapper/ReadModel及Harness目录前/后挂起两种关闭实例恢复2/2通过，受控业务写入计数0/1符合预期且无重复。随后停止仅本轮的MySQL进程。未读取应用业务库配置或操作业务库；新增表/迁移为0。
- Windows资产检查、前端82/82及TypeScript/生产构建通过。测试/性能工具均留在test/scripts，不添加运行服务或产品调试入口。用户已明确不要求Linux双平台。
- 真实模型首轮r1/r2发现参数位置、隐式state、固定前缀后又拼接单位以及低输出token上限导致失败；保持拒绝规则，用兼容r3说明精确表达式并将测试max_tokens改6000，不强制UI/SOP或新增业务确认。r3固定60条合成场景，19/20适宜UI合法、普通问答20/20无loader；显式Skill提示样本7/10选择UI且7/7合法，原生Skill装配另由上面的真实Harness验证。故障集10/10Markdown，目录不可用请求为受控回执，不冒充真实OA测试。
- r3首次有1条RemoteDisconnected，单独重试后60/60收到回答；首轮与重试记录均保留。PC/H5分别重放60条经真实Java 4096-byte投影的回答：meeting5/5、procurement5/5、tickets4/5（1条自主Markdown）、readonly5/5、Skill7/10（3条自主Markdown）；合法UI的实际展示分别为5/5、5/5、4/4、5/5、7/7，正文截断0/60。不是扩大ReadModel或自动取全文的结果，无需触发截断全文专项。
- 当前本地交付目录`C:/Users/shanH/.codex/tmp/openui-delivery-20261208/`包含原始模型usage/失败/重试、投影、浏览器逐条统计、恢复JSONL与源工作区入口；正式代码/报告在仓库，Notion仅保留阶段状态和入口。详细token、性能、依赖和发布门禁见随后的验收报告。P1技术验收不等于生产安全/数据/发布审批已通过。


### P1验收补充：真实来源ID提示与C1最终补丁

- 额外三条明确要求只读界面/保留来源的真实模型测试发现：模型虽生成合法ToolResult，却将toolName误作callId，实际ToolResultResolver/浏览器均安全拒绝（0/3展示）。没有把测试的错误ID改为可通过，也没有放松同轮在前/原始结果规则。
- 在现有onModelCall请求副本中，只有当前完整目录已提供时，补充最多4组已在上下文出现的toolCallId/toolName短提示；不包含正文、不改业务结果块、原SessionLog/模型配对/权限/审批不变，不将该提示当授权或结果来源证明。普通问答无目录时不产生该提示，无新工具/表/抽象层。
- 使用相同业务意图和合成工具返回复测，3/3生成真实opaque callId，实际Java来源解析通过，PC/H5六次只读展示全部通过。新Harness用例验证原始业务结果未改、真实工具一次、无审批新增、内部目录不在映射中；最初测试错误假设SDK不合并SYSTEM消息，已改为校验最终提示的结构化列表，未削弱产品边界。
- 本轮完整JUnit224例加该新增来源用例，共225个不同用例已通过；新补丁关键组37例初轮1个测试断言失败，修正后5/5目录用例复验通过，其余32例已通过。源代码最终补丁/制品身份见验收报告。浏览器main45/45、approval59/59、按需PC/H5 2/2、模型PC/H5 2/2、性能1/1、来源1/1，通过去重共72个不同用例（重复不累计）。


### 最终交付身份与跨进程补证

C1完整运行时代码固定于`4aa650305e9deded0895adda6a1408b55ef3d852`，本地JAR SHA256 `DB5E6C8751D20F4EF9192AAFE6B5866A09EF8A950E33A059346FADFD05173553`，前端ZIP `3405BC6AEB9053EC5AB048FCDA3766EAF4FDE27736059333BD3D1C27D9260C41`。已验证JAR实际包含r1/r2/r3且hash匹配manifest。最终另用8个独立Java进程执行4组prepare退出→resume新进程恢复，使用持久化隔离MySQL/原SDK journal，全部通过，记录不同PID与计数，未删源日志。源码、原始证据与identity分别留仓库和本地交付目录。完整T01–T15、token/展示/性能、未测项、依赖门禁及回滚操作见[验收与发布审批材料](../reports/2026-12-08-openui-acceptance.md)。P2仍未授权；Notion最终同步曾发生MCP传输故障，连接恢复后已补同步并逐页读回：C0/C1已完成、主任务和发布材料待验收，生产门禁仍未放行。


### 继续收尾：补齐本地浏览器端到端与资源实测

按用户继续未完成工作的要求，新增既有隔离测试服务的受控普通首chunk样例及独立Playwright配置，无产品代码/服务/依赖变化。浏览器从点击发送经过真实REST/Inbox/SessionLog/投影/SSE到首文本可见，inline/on-demand各100轮、3对预热后交错采样，p50为1384.75/1383.71ms，p95为1910.64/1916.37ms，按需p95仅+0.30%，均无UI runtime下载。另用实际Renderer、原组件/CSS/ThemeProvider对500组件/15340-byte完整程序做100次本地更新；冷启动长任务51ms一次，稳态0次>50ms，堆采样49,701,260→43,870,434 bytes（不作长期无泄漏承诺）。两个不同新用例通过，浏览器累计去重74例。原始正文4096-byte限制不变，专用夹具不进入产品。证据与复现配置见验收报告。生产设备/网络/长会话/运维SLO及P2门禁仍未放行。

## 16. 两项缺陷修复及既有 P1 复核

本次从ac5f11b实际HEAD接手，未切换/重置，无关未跟踪内容全部保留。旧C0/C1制品均含两处缺陷，不能再作为已修复安全版本；历史完成、模型和测试记录仍保留。新增真实行为失败回归后，原位修复所有模型字段仅内存和全部groups在途+缓存统一2MiB预算；原提交锁/requestId/回执/Skill/MCP/SessionLog不变。P1 loader/恢复不重复建设。详见[缺陷修复复核报告](../reports/2026-12-08-openui-defect-recheck.md)，记录本次与历史测试、适用commit、重建包身份和未释放的生产门槛。

## 17. P2 发布准备收尾（2026-12-09，后续编码前记录）

从b34b4d6接续，不重开全面审查或重建P1。P0两项缺陷已在a251c42修复，P1.1/P1.2本地技术复核通过；旧草稿迁移提示为非阻塞细节。P2.1本地模型/token/浏览器/性能证据按4aa6503/ac5f11b及修复包的适用范围复用；本阶段仅做制品/证据hash、源码差异和迁移脚本清单核验，未机械全跑。P2.2隔离MySQL/跨JVM恢复已有历史证据，目标库/部署/SLO/批准用户观察仍未完成，不以本机通过替代。

正式C1源码组合固定为后端4aa6503 + 前端a251c42（含两项修复和新格式完整恢复），配套r1/r2/r3和配置身份；旧C0及旧c1/frontend.zip仅历史，不能作本次正式回滚组合。当前本地参考包含既有本地配置，生产必须同源重制、外置秘密并登记新SHA，不直接分发参考JAR。

P2材料统一维护在[验收报告的P2发布准备与审批收尾](../reports/2026-12-08-openui-acceptance.md#p2-发布准备与审批收尾2026-12-09)：R01–R10风险/责任建议，目标配置及V2–V25手工迁移顺序，Q0–Q8发布/停用/恢复操作，G01–G10逐项发布验收与审批。文件身份核验见[发布清单](../reports/2026-12-09-openui-release-manifest.json)。其中关闭顺序为停止新按需/关闭生成→关闭交互→关闭渲染，紧急时同批全关；恢复为渲染→交互→inline生成→另批on-demand。60秒能力收敛与10分钟恢复均待目标演练。

本阶段材料准备完成，主任务/发布任务待验收；C0/C1本地技术范围已完成。安全/许可/字体遥测与原追踪、目标生产制品/配置/迁移、数据治理、目标性能/SLO、成本接受、批准PC名单与≥100轮/≥1工作日观察及H5独立批准均保持发布条件，不提前放行。Notion最新结果见[同步记录顶部](../reports/2026-12-08-openui-notion-sync.md)。

## 18. 对照方案与源码后的本地编码补齐（2026-12-09）

用户进一步要求定位实际未完成的实现并直接编码，从da247ac接续。既有loader/新格式持久化恢复/ToolResult/审批不重复建设；目标环境、签核和观察窗口仍是外部条件。此次确认并补齐的是§6.2/6.3/6.5和T06/T11/T13的下列实现缺口，源码提交`80a23907a2685d6be808bff12baca58fa4386ac8`：

| 缺口 | 本地实现 |
| --- | --- |
| 短Slider程序可在官方组件内展开超预算离散选项/刻度 | 既有policy在Renderer前检查固定字面量范围/步长，离散派生集合≤1000、默认/绑定值1–2个合法滑块值；不支持动态范围，不新建求值或资源证明框架 |
| 只读fieldset没有封住非原生控件的键盘/指针入口 | 沿用共享包装，先于组件处理器拦截只读键盘（保留Tab）/pointerdown；历史ToolResult翻页保持可用 |
| 模型负数/非整数字段长度规则可在DOM setter抛错 | Input规则在准入时验证非负安全整数字面量，支持直接规则对象与命名规则对象；非法块降级，不挂载控件 |
| Slider/Chips等数组字段在虚拟行重挂后丢失，恢复后字段封装标记缺失 | 内存草稿保留有界标量数组和官方字段自己的componentType键（含undefined）；恢复后的提交仍只发字段值。嵌套/非法/超额数组不部分恢复 |
| 内存草稿没有24小时到期逻辑 | 读写时清理到期内存；恢复存储记录沿用原到期时间，不延长TTL；存储不可用也到期。仍只将摘要/提交标记写format3，模型值不落盘 |

相关单测40/40；浏览器31个不同用例最终通过（首次30个29通过/1失败，修正字段封装后6项定向复验全部通过，含1个新增非法长度规则用例）；TypeScript、资产检查和生产构建通过。旧60条模型输出在当前准入与官方parser下重放，26个原合法UI仍合法，未调用provider。没有重跑后端/MySQL/跨JVM或历史性能，没有改后端、目录资产、锁文件、配置、Read Model或原审批/权限。失败与复验范围见[复核报告后续编码段](../reports/2026-12-08-openui-defect-recheck.md)。当前前端源码为80a2390，a251c42只保留历史身份；当前制品以[发布清单](../reports/2026-12-09-openui-release-manifest.json)为准，生产门禁继续保留。

## 19. 剩余编码项复核与完成范围（2026-12-09，当前）

从61eefa0接续，对照具体契约和源码发现并修复三处真实缺口，源码提交`43b61918e0ce9f4071f4c65b573206e0f0233fdf`。本轮7个产品文件、3个测试文件；不重建既有模块，不新增服务/表/权限，不升级依赖或修改运行配置。

| 新确认缺口 | 当前实现 / 证据 |
| --- | --- |
| T06/§7.1：回答替换/卸载只忽略旧结果回调，未取消对应网络和缓存；缓存未区分所选变体 | 统一宿主group key包含user/thread/原answerId/contentVersion/displayVersion，由整条OpenUIReply清理自己的所有块。替换、降级/卸载取消旧组并释放在途预算，不误伤其他回答。微任务内识别StrictMode同key effect重放，保留活跃去重请求 |
| §6.1/6.2：长度规则准入仅覆盖Input | 按当前官方目录固定位置，对9个带rules控件统一校验非负安全整数minLength/maxLength，包括TextArea、Select、DatePicker、Slider及选择组；不复制schema、不放宽最小语法，非法块在挂载前降级 |
| §6.1/6.5：官方DatePicker单日/区间产生Date，原提交拒绝、草稿清为{} | 在既有有界JSON检查内，仅表单边界将有效原生日期转换为选中的本地日历YYYY-MM-DD，区间保留from/to，空表单值明确为null。context仍须纯JSON，不执行自定义toJSON/getter。内存保留受限原生Date副本，所有模型值仍不落盘 |

| 已批准范围 | owning source / 当前结论 |
| --- | --- |
| 内部按需目录、bootstrap、固定revision/hash、一次补载、请求副本压缩 | OpenUiCatalogTool / OpenUiTurnMiddleware / OpenUiPolicy及ChatSessions装配已实现；后端产品源码仍等于4aa6503，复用此前目录/恢复定向与跨JVM证据 |
| 新格式真实持久化恢复、原requestId/turnId/Skill pins、紧急Markdown | 既有C1恢复实现与报告保留；未重做Harness/Inbox/SessionLog，未以解码器代替恢复 |
| 完整/最终用途、4096-byte预览门禁、流式稳定性、变体、复制与分享 | answerDisplay / OpenUIReply / markdown及既有后端处理已实现；本轮相关单测和共享浏览器回归通过 |
| 官方组件/最小语法、预算、动作、只读、资源与输入规则 | policy / sharedLibrary / actions，含§18和本轮修复；无自建DSL求值/证明系统；OpenUrl保持未开放，不属于遗漏功能 |
| 真实结果资格、同轮在前来源、内部目录隔离、4来源/2并发/2MiB、取消和缓存 | ToolResult / resultReads / toolResults与既有Resolver已实现；本轮真实组件生命周期及预算回归通过 |
| 表单作用域提交、草稿、账号隔离、TTL与日期控件 | actions / drafts / scope及既有AuthGate；本轮单日/区间重挂后发送原会话可见消息通过，无业务工具写入 |
| PC/H5能力协商、生成/渲染/交互关闭、冻结重试 | capabilities / threadStore / submitMessage及原服务端策略已实现；共享回归覆盖PC/H5、8组合和原请求冻结 |

本轮最终相关单测44/44、共享浏览器36/36，资产检查/TypeScript/生产构建通过；复制的旧60条模型投影用当前policy/官方parser重放，原26/26合法UI保留、原截断0/60，未调用provider。原后端45/225、MySQL/跨JVM及性能仅按4aa6503/ac5f11b版本复用，未冒充本轮重跑。完整失败、修复与制品身份见[复核报告最新段](../reports/2026-12-08-openui-defect-recheck.md)及[发布清单](../reports/2026-12-09-openui-release-manifest.json)。

**本轮对照范围内，未再确认其他尚未落地的功能编码项。** 条件性历史撤权/字段投影、OpenUrl开放、破坏性协议升级、大原始正文完整加载均非本轮批准范围；旧草稿迁移提示非阻塞。剩余为验收报告G01–G10：生产净化制品及目标配置/迁移核验，安全/许可/字体与遥测/追踪处置和数据治理确认，目标设备网络/长会话性能、60秒能力收敛/10分钟运维恢复演练，模型费用/延迟接受，批准PC≥5人/≥100轮/≥1工作日观察计划与结果、H5独立批准及生产放行。这些没有外部证据，不记为通过，也不通过硬编码名单/权限/阈值代签。
