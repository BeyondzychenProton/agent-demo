# OpenUI 通用回复能力与会议迁移

用户于 2026-12-07 先确认会议最小接入，随后确认按开源源码选型实现共享目录、通用动作和 ToolResult，再迁移会议场景并回归。业务时间仍按北京时间解释。设计与研究见既有 Notion 任务《参照 QwenPaw 的 OpenUI 方式优化 Agent 回复》。

## 当前通用能力设计（2026-12-07）

平台统一接入 OpenUI 官方组件目录，Skill 负责业务步骤和信息要求，模型据共享目录组合界面。普通 Skill 不要求 ui.json 或专属 React/Java 注册；可选示例仍是普通 Skill 资源，不引入新发布系统。沿用 lang-core/react-lang 1.0.0，接入兼容的 react-ui/react-headless 0.18.0；依赖元数据支持本项目 React 19。主要工程参考为 QwenPaw `09b2bb76bd53cd8c6cd7172c1d195d2a7b7f3666` 的共享目录、流式稳定身份及动作回传，不引入其插件宿主。

### 目录、渲染与动作

- `sharedCatalog.ts` 以官方库扩展一个通用 ToolResult，生成 `chat-ui-v1.txt`。新目录不包含 MeetingForm/MeetingResult 或会议流程规则；前端请求发送 `chat-ui-v1`，后端同时保留 `meeting-v1` 和原提示资产，用已受理轮次中的原提示恢复。
- `sharedLibrary.tsx` 将官方具名子项与稳定 React 身份关联，兼容旧会议组件；`OpenUIReply.tsx` 只管理解析、草稿、当前原始回答的动作资格和错误边界，不再接受 MeetingFields。`legacyMeeting.tsx` 仅保留历史渲染与旧请求兼容。
- 原生 Form/字段校验和响应式状态由官方运行时负责。`actions.ts` 将 ToAssistant 的可读说明、显式 context 和当前 Form 的字段转换为 JSON 形式的可见用户消息，不提交其他 Form 或整个本地 store。消息上限与后端一致为 8000 字符。
- Set/Reset 保持本地交互；外发通过原 submitMessage、同步提交锁、原 requestId 重试和 accepted/uncertain/rejected 处理。OpenUrl 仅允许 HTTP(S)。Query/Mutation、直接工具 provider、脚本及历史 patch 仍不接入。
- 官方样式在构建时打包、加聊天/弹层作用域，并与提示资产一起检查一致性；ThemeProvider 的主要颜色映射宿主变量，避免污染后台或登录页面。

表单原生校验改善即时反馈，不能代替工具的业务校验。会议起止时间关系、人员确认等强制业务规则仍由 Skill/原工具执行链保证。前端不建立自定义业务校验 DSL，不把显式技能设置成永久会话默认。

### ToolResult 的来源契约

模型只可传 `toolCallId`、JSON Pointer `path`、`columns[{label,path}]` 及 `view`（table/keyValue/json），不能提供替代 rows 或业务成功状态。会话、用户、轮次及来源回答取自宿主实际上下文。普通模型表格可用于计划/示例，真实业务结果区域统一通过 ToolResult 引用。

优先读取同轮次、在回答之前的完整工具卡片。卡片不在当前窗口或 result 只剩分块预览时，调用 `GET /api/v2/threads/{id}/tool-results/{toolCallId}?answerId={原条目ID}`。接口先核对登录身份与会话归属，再用真实回答轮次构造工具条目定位，从原始投影读取完整结果；要求原始最终完成回答、调用 ID 匹配、来源同轮且在前、工具已完成或失败。它不重新执行业务工具，也不增加数据库表。

路径读取只沿对象自身字段，不执行表达式或访问原型链。原值转成文本后交给官方表格，工具返回中的伪 UI 节点不会当组件执行。状态展示使用原 status/resolutionStatus/verified/message，执行 completed 不代表业务成功；CREATED 与 VERIFIED 保留为不同原值。不存在的来源或路径明确降级，不补造数据。

有界展示：最多 20 列、前 100 行，单元格最多 2000 字符；JSON 视图最多 32000 字符并说明截断。只读回取的原始结果超过 512000 字符时提示通过原工具记录分块查看，避免新接口绕过有界读模型。上述限制不改变权威日志。

### 迁移及验收

会议样例用原生 Form/FormControl/Input/Select/TextArea 与 ToAssistant 表达，不再把 MeetingForm 注册进新目录；结果以 ToolResult 选择 `/result/rooms` 等真实字段。隔离端到端用例加载 `ag-ui/src/test/resources/openui/meeting.openui`；这是测试/接入示例，不代表修改了线上 Skill 或 OA。

回归覆盖三种不需要专属组件的场景：会议条件表单、采购数量本地测算、测试工单查询。保留旧会议、流式稳定身份、sessionStorage、历史只读、账号隔离、同请求重试、显式 Skill 选择、审批/业务选择、回答重写和静态分享。后端新增来源越界、非最终回答、较晚调用、窗口外和大结果读取检查；真实 OA 预约全流程单独待验证。本轮结果在文末记录，以实际运行证据为准。

参考：[QwenPaw 共享目录](https://github.com/agentscope-ai/QwenPaw/blob/09b2bb76bd53cd8c6cd7172c1d195d2a7b7f3666/plugins/bundle/qwenpaw-openui/frontend/src/library.tsx)、[统一动作](https://github.com/agentscope-ai/QwenPaw/blob/09b2bb76bd53cd8c6cd7172c1d195d2a7b7f3666/plugins/bundle/qwenpaw-openui/frontend/src/actions.ts)、[OpenUI 1.0.0 Table schema](https://github.com/thesysdev/openui/blob/f7109dd01b7bdfb14c8c9006eaca5a8b3cfc3a20/packages/react-ui/src/genui-lib/Table/schema.ts)。QwenPaw 参考与本项目的差异：本项目保留同标签页草稿恢复、原始回答动作资格和真实工具来源约束。

## 首轮会议兼容范围（meeting-v1，保留历史约定）

使用 OpenUI react-lang 1.0.0 与 lang-core 1.0.0，只注册 MeetingForm 与 MeetingResult。前者是本地条件编辑，后者通过当前消息上下文和 toolCallId 读取同轮次、位于本回答之前的现有工具卡片结果。模型不能在结果组件中另填房间或预约状态。源缺失时回退说明，不补造数据。

Markdown 按语法树识别顶层 UI 代码块；普通代码示例不执行。流式期间不允许提交，未完成语法不作为完整程序执行。运行时和组件类型保持稳定。没有 Query/Mutation、脚本或直接业务工具执行入口。

输入框与表单共用发送函数和 threadStore 同步锁。提交能力标记 meeting-v1，每个已接收输入保存其目录提示；重试、重启及审批恢复使用原说明。没有能力标记的新请求不继承上一轮 UI 设置。

会议主题、参与人姓名、北京时间范围、时长、楼层、备注和发起人参与意图进入可见消息。时区显式按 UTC+8 格式化，不依赖浏览器时区。人员、时段及房间选择仍走既有 choice，会议写入沿用 ASK 审批。

草稿按用户/会话/原消息/块身份存入 sessionStorage，并在虚拟行外保留内存缓存。追加不改身份；真实正文替换使旧草稿失效。只有当前最后一条已完成原始回答的表单可提交，执行中、历史、过程输出、重写展示和已接收表单均只读。回执丢失使用原 requestId 核对，不生成新请求。退出登录或换账号清除 UI 草稿。

查询业务状态与框架执行状态分开：room.search 的 INVALID_ARGUMENT 即便外层 completed 也不能显示成功；rooms[].chamberId 对应预约输入 roomId，maxPeople 为容量。CREATED 只表示创建，VERIFIED 且 verified=true 才是已核验。正式 outputSchema 未提供，解析仅限已核对的业务结构。

分享页以 CommonMark AST 替换活动 UI 代码块，保留中文摘要与只读提示，不加载 UI 运行时或草稿。

## 实施顺序与验收

- [x] 注册官方运行时与两个组件，组件 schema 生成后端提示资产，校验资产与代码一致。
- [x] 共用发送链路；能力元数据固定并在恢复时复用。
- [x] 表单校验、会话隔离、同轮结果引用、业务失败和缺失源降级。
- [x] 节点流式追加不反复挂载，生成中无外发动作；完整/错误/未知组件可正确落定。
- [x] 滚动离屏和刷新恢复草稿，历史表单只读，账号切换不继承草稿。
- [x] 同帧连按只受理一次；HTTP 超时/回执丢失后原请求号及消息保持不变。
- [x] 后端验证普通客户端兼容、同请求幂等、轮次能力隔离及恢复；前端生产构建与浏览器验证。

不执行真实 OA 会议写入，不修改数据库、现有 Skill 或审批策略，不新增业务 API。真实模型/OA 联调与完整会议预约业务验收是后续验证，不能由受控测试替代。

## 首轮会议实施与验证结果（2026-12-07，历史记录）

已实现并在隔离环境验证最小链路。原会话 REST 提交与 SessionLog 为生产代码；端到端测试的模型和会议查询工具使用受控替身，不连接真实 OA。没有创建或取消真实会议，没有修改 Skill/审批策略，没有应用数据库迁移，尚未提交或部署。

- `npm test`：65 项通过。
- `mvn -o -q '-Dtest=OpenUiTurnTest,ChatShareTest,ChatInteractionDesignTest' test`（从 clean 构建）：8 项通过，无跳过。覆盖能力隔离、同请求复用、挂起重启恢复、原业务选择及分享。
- `npx playwright test --config playwright.openui.config.ts --reporter=line`：19 项通过；随后对真实主题状态和计算颜色补充断言，H5/深色模式/存储受限定向用例再次通过。独立测试端口 18089/15175，使用临时工作区和 H2，不复用业务后端。
- `npm run build`：通过（包含提示资产一致性检查和 TypeScript 校验）；构建仍有大分块体积提示。
- `git diff --check`：通过。

浏览器证据：`frontend/test-results/openui-meeting-dark.png`（H5/深色主题定向复核保留；此前窄屏截图由 Playwright 后续运行清理）。验证日志：`frontend/openui-final-e2e.log`、`frontend/openui-unit-all.log`、`frontend/openui-backend-clean-test.log`、`frontend/openui-build.log`；后端报告在 `ag-ui/target/surefire-reports/`，均为本地构建/测试产物。

遇到并处理的集成边界：React 19 使用 react-markdown 10.1.0；OpenUI 默认编辑提示改为完整程序约定；固定版本运行时的开发调试浮层不自动挂入用户页面；可选草稿存储故障不改变登录身份或已确认 HTTP 回执。

使用方式：重启包含新资源的后端并刷新前端，在当前聊天发送“帮我安排一场会议，先用会议条件表单收集信息”。有 meeting-v1 能力标记时，模型收到两个组件的目录说明；是否正确选择组件及生成真实 toolCallId，仍需使用真实模型在实际环境验收。

未覆盖：真实模型生成质量、真实 OA 新查询或写入、跨设备草稿、超过当前读模型窗口的结果回取。源工具结果未加载时明确降级，不伪造内容。完整会议预约和用户主观验收仍留在原任务中继续。

## 通用能力实施与验证结果（2026-12-07）

共享官方目录、通用动作、ToolResult 来源接口及会议迁移均已在本地实现。原 `meeting-v1` 兼容保留，新目录为 `chat-ui-v1`；没有修改在线 Skill 或审批策略，没有数据库迁移，没有真实 OA 业务调用或写入。代码尚未提交或部署；业务环境需要重启包含新资源的后端并刷新前端。

### 实际检查

- `npm test`：71 项通过，无失败或跳过，包括官方目录的会议样例解析预检、动作作用域、路径验证及旧提交重试。
- 后端相关回归共 28 项通过、无跳过：OpenUiTurnTest、ToolResultResolverTest、ReadModelStoreTest、ThreadViewTest、ChatShareTest、ChatInteractionDesignTest、ChatSessionsSkillWiringTest、SkillApprovalVersionTest。分组运行后检查对应 Surefire 报告；目录提示最后调整后另行重跑 OpenUiTurnTest 通过。
- `npx playwright test --config playwright.openui.config.ts --reporter=line`：28 项通过；最后的围栏/JSON Pointer 约定调整后，对原生会议闭环和通用 UI 的 10 项定向复验全部通过。不是把两轮计成 38 个不同用例。
- `npm run build`：通过，包含 TypeScript 与目录/样式资产一致性检查。普通入口脚本约 331 kB；OpenUI 模块约 2.07 MB（gzip 约 595 kB），按需加载，构建仍有大分块提示。
- `git diff --check`：通过。核对安装前锁文件后，仅已有 postcss 及其关联的 nanoid/source-map-js 版本变化，新增依赖围绕官方 UI 与构建资产；没有无关依赖的大面积版本漂移。

浏览器验证覆盖会议表单、采购本地计算、测试工单、当前字段可见提交、同帧连按、刷新草稿、流式节点保持、只读历史与结果翻页、账号/存储受限、H5、深色主题，以及原选择/审批、回答分类/重写和分享。原生端到端为浏览器 → 原 REST/Inbox/SessionLog → 脚本模型/受控工具 → 分块预览之外的完整结果接口 → ToolResult → 刷新回放，不拦截该链路的 REST/读模型接口。

### 真实模型生成抽查

使用当前本地配置的 `deepseek-v4.1-flash-1017`，分别请求会议信息收集、采购预算联动及测试工具结果引用。仅发送通用目录、虚构条件及测试记录，不挂载或执行 OA 工具。

第一轮发现生成格式有歧义：部分回答把活动界面放入静态 text 示例或使用 openui 标签，结果列有裸字段名。通用提示现已明确活动界面必须使用准确的 openui-lang 围栏（演示也一样），所有非空结果路径使用以 `/` 开头的 JSON Pointer；schema 同时拒绝裸字段路径。调整后重新生成三类样本，全部包含可识别活动块，通过官方解析器的组件/参数检查，无未解析引用、未完成程序或 Query/Mutation。

这是 3 类小样本生成语法抽查，不等于所有模型、所有业务的稳定性评测；浏览器交互回归仍使用受控程序与工具。真实 OA 查询/预约全流程、用户对本轮新界面的主观验收、跨设备草稿及超过只读回取上限的结果不在本轮完成范围内。

### 证据与保留边界

本地日志：`frontend/openui-shared-unit.log`、`frontend/openui-shared-build.log`、`frontend/openui-shared-e2e.log`、`frontend/openui-shared-final-regression.log`、`frontend/openui-shared-model.log`、`ag-ui/openui-shared-backend.log`、`ag-ui/openui-shared-source-regression.log`、`ag-ui/openui-shared-catalog-regression.log`。当前保留截图为 `frontend/test-results/openui-shared-mobile.png` 和 `frontend/test-results/openui-shared-dark.png`，已目视检查；再次运行 Playwright 可能清理旧产物。模拟视图断开 SSE 时会显示连接提示，截图不是业务环境连通性证明。

依赖审计仍有 23 项告警（6 low、17 high），涉及既有依赖及新增 UI 库的上游链路；本轮已将新增构建用 postcss 调整到修复版本，没有做强制跨版本升级。版本和调用范围已记录，不能将构建/功能测试通过写成依赖审计已清零。
