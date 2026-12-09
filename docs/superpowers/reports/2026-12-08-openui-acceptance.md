# OpenUI P0/P1 本地验收与 P2 审批材料

> **当前编码交付：源码43b6191又补齐回答/变体生命周期的结果取消、9个带规则控件统一长度准入及DatePicker日期提交/内存恢复。最终相关单测44/44、共享浏览器36/36、构建通过，旧60条模型输出重放保留原26个合法UI。已批准范围内本轮未再确认其他未实现功能；逐项完成范围与仅剩外部条件见[方案§19](../plans/2026-12-08-smart-brain-openui-implementation.md#19-剩余编码项复核与完成范围2026-12-09当前)。当前前端ZIP为8fd6c5dd…8f7204e1，准确身份见下表及[发布清单](2026-12-09-openui-release-manifest.json)，生产仍未放行。**

> 上轮80a2390已补齐Slider派生集合、Input规则、只读键盘/指针、数组草稿/字段封装和内存TTL；40项单测、31个不同浏览器为当时范围，保留[历史复核记录](2026-12-08-openui-defect-recheck.md#后续本地编码补齐2026-12-09当前实现)。80a2390/a251c42旧包保持历史，不能替代当前全部修复。

> **当前审批入口（2026-12-09）：P0 两项缺陷已修复，P1.1/P1.2 本地技术复核通过；P2 发布准备材料已收尾，待负责人审阅和外部条件补证，尚不具备生产放行结论。** 最新制品、风险、操作与逐项签核见本文末「P2 发布准备与审批收尾」。旧草稿迁移提示为非阻塞细节，不列为发布前置。以下历史阶段计数按适用版本复用，不表示本阶段重跑。

> 后续缺陷复核：ac5f11b及原C0/C1存在草稿泄漏和并发预算两项缺陷，历史通过不能覆盖。当前修复、回归和新制品身份以[缺陷修复复核报告](2026-12-08-openui-defect-recheck.md)为准。以下225/82/74、模型和性能均为原阶段历史证据，不表示本次全部重跑；原4aa6503前端包不含修复。

日期：2026-12-08，Windows 11，Asia/Shanghai。仓库 `BeyondzychenProton/agent-demo`，工作分支 `cursor/Generative-UI-Engine`。以[实施方案](../plans/2026-12-08-smart-brain-openui-implementation.md) §6.2、10–13.2和用户本轮开工授权为准；用户明确不要求Linux双平台。

## 交付结论与构建

P0安全底座与P1完整按需执行/真实恢复已完成本地实施和技术验收。生产按需默认关闭，P2仍未获批；此报告不是上线许可。没有推送、部署、扩大灰度、真实OA操作、业务库变更、依赖升级或新增业务表。

| 阶段 | 本地提交 | 内容 |
| --- | --- | --- |
| P0.1 | `0f6d564` | 生成资产LF范围规范与跨CRLF比较修复；纳入原未跟踪的实施文档 |
| P0.2 | `247dfd3` | 原正文/完整变体/流式目的与结果资格；可读复制/分享 |
| P0.3 | `b8854c6` | 官方运行时前固定最小准入、组件/动作/字段/草稿/结果限额 |
| P0.4 / C0 | `171bff0` | 表达策略、PC/H5能力协商、内部目录Web摘要隔离和旧派生缓存重建 |
| P1.1 | `e5343ec` | 固定格式/目录的内部ToolBase、请求视图压缩、一次补载和恢复路径 |
| P1.2恢复候选 | `776523d39ed6446bae727643896fafa4771ed966` | 真实持久化/关闭实例/恢复、原生压缩、隔离MySQL、兼容目录及评测工具 |
| C1最终来源修复 | `4aa650305e9deded0895adda6a1408b55ef3d852` | 请求副本补最多4组调用ID/name提示；真实来源和权限校验不变 |

交付目录：`C:/Users/shanH/.codex/tmp/openui-delivery-20261208/`。C0与C1各自的`app.jar`、`frontend.zip`及最后的`identity.json`固定源码、锁文件、资产和制品SHA256。C1 JAR `DB5E6C8751D20F4EF9192AAFE6B5866A09EF8A950E33A059346FADFD05173553`，ZIP `3405BC6AEB9053EC5AB048FCDA3766EAF4FDE27736059333BD3D1C27D9260C41`。C0 JAR `A39CAA1D99231FB306D8839D0B0246702CE2CE65878A2417BDF3D49F8F60DBCA`，ZIP `A0AD6F82D6FFCF9E5A303F83A9BC651539C2F9AB37A6F8E050E8DD2EF0909557`。制品含仓库既有本地构建配置，只在本地保存；生产制品仍须按现有秘密配置管理流程重新准备，不能公开分发该本地包。

C1默认：generation/render/interaction/PC/H5关闭、用户集合空、generation-mode=inline、policyRevision=disabled；未修改应用配置。仅测试服务显式启用isolated策略。当前r3 SHA256 `0b488c4c3c6e975d339412f6172567482a7683e580c3979db959c7a22a4109ef`；r1 `24c794590afeed65a164bea1b9f9a382e635c7e264678798600405f63037ac77`、r2 `4c7f04ef03f6f0dd385c880ce8baecfe918b45b5a41a0960b03718450543de24` 均保留。r2/r3仅改提示与示例，组件schema/安全语法/历史含义不变。

## 自动化与证据

- 前端 `npm test`：82/82；`npm run openui:check`、TypeScript与生产构建通过。日志`frontend/openui-p12-{unit-final,check-final,build}.log`（最终构建另见c1-build）。
- 后端 `mvn -o -q test`：全套224例，首次221通过、3例因缺显式MySQL环境跳过；随后以3个全新本机隔离库补跑`McpMySqlIntegrationTest,DirectoryMySqlIntegrationTest,PermissionMySqlIntegrationTest`，3/3通过。随后新增真实来源提示Harness用例，关键组37例中36例直接通过，1个SDK合并SYSTEM的测试假设修正后目录5/5复验。最终225个不同用例通过、0失败/错误/剩余跳过。`junit-final.json`和Surefire逐类报告可复核，不将历史测试数冒充本轮。
- P1关键组37例覆盖目录/Policy/旧版本/Skill装配/来源/Skill撤权与恢复；其中`OpenUiCatalogRecoveryTest`10/10。真实模型样本与原生恢复用途分开，不用脚本模型证明真实模型质量。
- 浏览器回归：独立后端、`reuseExistingServer:false`，无业务配置/OA；main OpenUI套件45例，approval套件59/59（包含重复安全回归）。另有新PC/H5按需链路2例、PC/H5真实模型逐条回放2例、生产前端资产性能1例、真实模型ToolResult来源回放1例。重复用例不重复累计，总计74个不同浏览器用例通过（含后续新增首文本/资源2例）。
- 早期失败已定位并复验：生成资产CRLF、旧Mockito缺approvalDisplay stub、SSE测试错误序列化包装对象、React capture覆盖value tracker、H5测试错误套用桌面placeholder/Enter，以及并行Playwright争用报告目录。测试工具新增类型错误已修正并重新编译。没有为通过测试删日志、放宽安全边界或改业务审批。

复现入口（在对应目录执行）：

```powershell
# frontend
npm run openui:check
npm test
npm run build
npx playwright test --config playwright.openui.config.ts
npx playwright test --config playwright.approval.config.ts
npx playwright test --config playwright.openui-catalog.config.ts
npx playwright test --config playwright.openui-latency.config.ts
# ag-ui
mvn -o -q test
```

评测/性能/恢复的原始命令、固定输入和工具分别在 `frontend/scripts/evaluate-openui-model.py`、`validate-openui-evaluation.mjs`、`OpenUiEvaluationProjection`、`OpenUiHarnessBenchmark`、`OpenUiMysqlRecovery`及对应Playwright测试。真实模型脚本只在内存读取现有模型配置，不输出凭证；输出必须指向受控本地目录。评测前需生成`ag-ui/target/openui-model-projection.json`，使用evaluation配置（含实际生产构建preview）；完整步骤见交付目录README。不要并行重用同一Playwright输出目录。

## T01–T15覆盖与边界

| ID | 本轮证据入口 | 结论 |
| --- | --- | --- |
| T01 | OpenUiTurnTest、OpenUiCatalogTest、真实模型ordinary20及关render网络测试 | 普通无loader/全文、静态例子不激活、0额外业务请求 |
| T02 | openui-shared/openui-meeting E2E、会议fixture、三类结果模型来源样本 | 会议/采购/工单及原choice/审批通过 |
| T03 | openui-meeting流式身份、openui-shared非最终读取、openuiDisplay单测 | 流式inert/最终错误清空/过程和中断不取结果 |
| T04 | ReadModelStoreTest、openui-shared PC/H5投影、模型60×2回放 | 4095/4096/4097与完整变体分支；正文0/60截断 |
| T05 | openuiPolicy/openuiShared单测、安全E2E | 最小语法/派生增长/输入/URL/XSS/pattern预算拒绝，未写求值/类型/资源证明框架；500组件预算程序的100次更新/长任务/堆观测已补测，保留冷启动51ms记录 |
| T06 | 流式/离屏草稿、SSE重连/翻页与账号缓存单测和E2E | 原状态/版本与请求隔离，取消旧读取 |
| T07 | ToolResultResolverTest、来源E2E、OpenUiPolicyTest与旧MeetingResult | 本地/远程/跨轮/跨用户/内部结果拒绝 |
| T08 | 同源去重/2并发4来源/业务错误/非法path E2E | 原状态保留、结果限额提示，不调用MCP补结果 |
| T09 | ChatShareTest/SharedPageSecurityTest/ChatInteractionDesignTest、复制/分享/重写E2E、旧缓存重建 | 所选全文可读复制；匿名无runtime/动作；全部内部Web副本仅摘要 |
| T10 | 提交与同requestId回执不确定/冻结重试E2E、原后端幂等测试 | 复用原锁与原请求，0重复受理 |
| T11 | openuiMeeting/openuiShared/threadStore单测、草稿/退出账号切换E2E | 敏感值仅内存、TTL/配额/存储异常不破坏回执 |
| T12 | SkillApprovalVersionTest10、ChatSessionsSkillWiringTest、目录并发/冲突测试 | 显式Skill/撤权/原审批、内部非MCP且无审批 |
| T13 | OpenUiPolicyTest、8组合+冻结重试E2E、PC/H5按需闭环 | 表达开关正交；0新ACL，原鉴权/工具权限不绕过 |
| T14 | OpenUiCatalogRecoveryTest10、OpenUiMysqlRecovery2、跨进程8 JVM/4组、C1身份 | 原生压缩/有限补载、缺失/hash、旧r1/兼容revision、真实挂起重启并保留日志 |
| T15 | 此报告token/模型/性能、audit、24迁移、3个MySQL测试与回滚材料 | 本地证据已交付；依赖/生产SLO/数据治理/生产灰度门禁仍未放行 |

## 模型、token与4 KiB

固定部署模型名 `deepseek-v4.1-flash-1017`，temperature=0、max_tokens=6000、非流式请求、最大并发3，无业务工具/OA。固定60条：普通20、适宜UI20（四类各5）、显式Skill提示10、目录不可用10；代表场景有重复采样，覆盖不代表真实业务分布。Skill评测是选定Skill说明的合成输入，真实SelectedChatSkill/版本/撤权由JUnit验证。恢复故障集为受控模型协议回执，真正重启由后面的Harness证据证明。

r1首轮因2200输出上限出现未闭合；r2复测仍有尾部字符串拼接等拒绝项；r3在不扩大语法的前提下明确参数与示例。首轮r1/r3各有一次网络失败，分别保留原记录并单独重试；r3最终60/60有回答。全套最终样本未主动修补模型输出或挑选成功子集。适宜UI19/20（门槛18/20），另1条自主Markdown；普通20/20无loader。失败集10/10Markdown，0业务重复执行。

以下是每个端各自重放全部60条的同一结果；`合法/尝试`与`实际展示/合法`分母不同。4KiB投影来自真实Java ReadModel，不是浏览器模拟截断。`details.text`标记出现即禁止激活UI。

| 分类 | 回答数 | 字节范围（UTF-8） | UI尝试 | 合法/尝试 | 截断/合法 | PC实际展示/合法 | H5实际展示/合法 |
| --- | ---: | --- | ---: | --- | --- | --- | --- |
| 会议 | 5 | 1007–1401 | 5 | 5/5 | 0/5 | 5/5 | 5/5 |
| 采购测算 | 5 | 986–1279 | 5 | 5/5 | 0/5 | 5/5 | 5/5 |
| 工单 | 5 | 763–1214 | 4 | 4/4 | 0/4 | 4/4 | 4/4 |
| 只读计划 | 5 | 678–937 | 5 | 5/5 | 0/5 | 5/5 | 5/5 |
| 显式Skill提示 | 10 | 695–1505 | 7 | 7/7 | 0/7 | 7/7 | 7/7 |
| 普通问答 | 20 | 394–1400 | 0 | 不适用 | 不适用 | 0次UI | 0次UI |
| 目录不可用 | 10 | 439–1567 | 0 | 不适用 | 不适用 | 0次UI | 0次UI |

整体截断0/60；各端26/26合法UI实际显示。合法率达到100%不意味着所有回答都强制UI。保留原4096-byte/1024-codepoint预览限制；P0另测4095/4096/4097，最后一条截断后UI/结果读取均0。当前无同类反复截断，不触发有界完整正文专项。

额外真实模型来源场景：普通“展示受控结果”3条中2条Markdown、1条复制成计划Table，0条ToolResult（保留该观察）；明确用户意图为“只读界面并保留来源引用”后，3/3自主loader、3/3生成合法ToolResult，但初轮将toolName当callId，实际来源读取0/3失败；保留失败证据。已修复为在加载目录后的请求副本中补最多4组上下文调用ID/name短提示，不含业务正文、不改结果或资格校验。同意图复测3/3正确opaque callId、540–578 bytes。结果为受控工具合成数据；源ID/顺序/轮次经过实际ToolResultResolver校验再送PC/H5回放。此定向成功不覆盖掉普通请求的选择差异。

Provider实际usage探针（同输入，不按字节估token）：base=40、bootstrap+schema=423（UI增量383）、当前全文r3=5907、旧inline=9275 prompt tokens。新增引导仅旧目录增量的4.15%。r3普通20条 prompt9140/completion6054/total15194，inline同20条 prompt186170/completion6494/total192664：总token下降92.11%，prompt下降95.09%。缓存prompt分别7680与165888；cached包含在prompt内，不重复相加、不据此推断账单节省。UI20条共39次模型请求（19次额外目录往返）、146332 total tokens；Skill10条17请求/57267 token，故障10条19请求/12598 token。

网络整轮响应（非TTFT，受provider波动）：普通20条p50/p95=3488/5662ms，UI20条8425/12107ms，Skill10条8629/13979ms，故障10条6330/9162ms。额外往返成本真实存在；上线负责人仍须接受该延迟与费用。

## 性能、依赖与网络

设备：i7-13650HX，20逻辑处理器，Windows11，JDK21.0.12.1；Chrome158.0.8127.108，无CPU/网络节流。本机同时执行其他验证，数值只代表此环境。

| 项目 | 样本与p50/p95 | 解释 |
| --- | --- | --- |
| inline普通首个模型文本 | 100，285.32/386.55ms | 真实Harness/持久化，受控模型，不含外网模型 |
| on-demand普通首个模型文本 | 100，299.29/384.86ms | p50+4.90%、p95-0.44%；非浏览器端到端TTFT |
| on-demand UI完成 | 100，910.61/1120.80ms | 受控Harness，含额外一轮工具，非浏览器首见 |
| 浏览器inline普通首文本 | 100，1384.75/1910.64ms | 点击→REST/Inbox/SessionLog→模型→投影/SSE→可见正文；3对预热后交错测量 |
| 浏览器on-demand普通首文本 | 100，1383.71/1916.37ms | p50-0.07%、p95+0.30%；两模式均0 UI runtime下载 |
| 前端冷缓存首见 | 30，1623.14/3162.05ms | 新浏览器context、生产构建preview、受控投影；从导航到可见UI，不含真实模型 |
| 前端热缓存首见 | 100，682.74/1260.77ms | 同浏览器缓存，真实官方Renderer；点击数量可正常本地更新 |
| 浏览器准入+官方parser | 100，0.40/0.70ms | 146-byte采购程序；不冒充复杂最大预算样本 |

Node实际模型26个合法UI程序循环100次，准入+官方parser p50/p95=0.26/0.47ms。P0恶意语法/资源/超预算拒绝、结果4来源2并发/2MiB、滚动草稿及流式保留身份另有测试。后续补测普通浏览器端到端首文本100+100：使用两个独立既有测试后端（inline/on-demand），同样100ms首chunk/500ms完成的受控模型、生产前端preview，交错采样以减少时间漂移；结果如上，p50/p95均在≤10%退化门槛内。不是直接在模型边界测量，也不混入外网provider波动。证据`openui-browser-ttft.json`，命令`npx playwright test --config playwright.openui-latency.config.ts`。

同套件另以专用测试夹具挂载实际官方Renderer、宿主组件、原official/openui CSS与ThemeProvider，测最大500组件预算程序（15340 UTF-8 bytes，完整程序准入，不是绕过ReadModel的产品入口），100次RAF驱动本地Set更新并断言可见数量到100。正式样本冷启动一次51ms长任务；稳态0次>50ms长任务。帧间隔p50/p95为16.8/29.4ms，最大33.4ms；堆采样49,701,260→43,870,434 bytes，未强制GC，不据短测宣称长期无泄漏。帧间隔/全部长任务和堆采样原值见`openui-browser-resources.json`；早期未加载宿主CSS的观测另存initial，不替代正式样本。原ReadModel4096-byte门槛不变，大原始回答仍禁止激活UI；该专用夹具只测Renderer预算上限。

本地可执行的首文本/长任务/堆观测已经补齐。真实生产设备/网络、长会话/批准用户观察、原部署追踪与10分钟运维切换SLO仍保留发布门禁，不把本机受控测量当生产SLO。

构建与同机P0.1相比入口gzip102.20→103.38kB（+1.15%），UI594.85→597.66kB（+0.47%）；普通无UI不下载runtime、关render不下载runtime/不回取结果已测。保留大chunk警告。安装包MIT/OpenUI许可已核对；原统计10项license缺失包含根项目，2026-12-09按同一锁文件排除根项目复核为9个依赖节点；24项MPL-2.0均为dev标记节点。仍需按实际生产分发物复核，未宣称全树许可清关。

本轮npm audit：23个受影响节点，17 high、6 low，critical0（包含传递影响，不是23个独立漏洞）。主要高危来自[Zod超大集合内存耗尽](https://github.com/advisories/GHSA-mrhx-c7xc-m3w5)与[Vite开发服务器/编辑器路径](https://github.com/advisories/GHSA-698v-4r3x-3vcv)等。OpenUI准入先限字节/AST/集合，再进入Zod；这不等于其他旧组件链路全部不可利用。Vite未用于生产服务，但开发面风险仍需处置；没有擅自npm audit fix/升级/正式豁免。审计JSON留本地，生产安全门禁未通过。

现有页面Google Fonts出站仍存在，UI新增资源URL/Markdown图像/OpenUrl未新增非宿主目的地；不能宣称整个应用零外网。OpenUI运行`publishObservability=false`；安装包postinstall有PostHog安装遥测，今后批准安装/CI应设置`OPENUI_TELEMETRY_DISABLED=1`或`DO_NOT_TRACK=1`。本轮没有重新安装依赖，未改用户全局环境；原Langfuse正文采集边界须单独审计。

## C1恢复、回滚与生产门禁

C1不是仅解码器：四个当前格式持久化案例均先接受on-demand、真正关闭实例、以inline接受模式重建，再沿原choice/approval继续。同requestId保持原turnId及完整pins；受控业务计数前0、审批后1；紧急关闭时业务事实继续、UI转Markdown。旧r1在当前manifest下也做了实际关闭恢复。原生压缩真实调用摘要模型；eviction低阈值使目录失去两次后关闭UI，全文执行恰2次；缺文件/hash损坏降级且保留原日志。

`openui-c1-recovery.jsonl`记录catalog hash、workspace、requestId/turnId、suspendedSeq/restoredSeq和实例数；源日志/Inbox位于其中的临时目录，未删除。另以8个独立JVM、隔离MySQL+实际SDK SQLite journal，在4组目录前/后×generation开/关场景完成prepare进程退出→resume新进程启动，4/4通过；记录不同PID、原metadata/turnId/seq与受控写入文件，证明跨进程持久化。证据`process-recovery/report.json`和每组原journal保留。隔离MySQL以实际Mapper再验证目录前/后挂起恢复2/2；V2–V25顺序24/24、3个现有MySQL集成测试补跑3/3。仅新本机数据库/数据目录，服务验证后已停止；真实部署数据库当前迁移状态仍未查验。

获批后的回滚操作材料（本轮没有执行生产操作）：

1. 记录运行commit、catalog hash、policyRevision、故障范围与接受中的requestId；保存源SessionLog/Inbox及既有MySQL备份策略。不要重新提交业务。
2. 先停止新on-demand接受：`chat.openui.generation-mode=inline`（若允许既有inline策略）；必要时`generation-enabled=false`紧急转Markdown。配置按原部署重启生效，不假设热更新。render/interaction可各自关闭；原choice/HITL审批保持。
3. 在线页面focus/visibility或30秒刷新收紧能力。验证普通问答、旧完整变体、待恢复新格式、原审批与ToolResult授权；不能靠UI开关撤销数据权限。
4. 如需代码回滚，只使用经验证且包含全部本地修复的C1组合：后端4aa6503 + 当前前端43b6191及r1/r2/r3资产，准确SHA与生产重制要求见本文末P2材料。旧80a2390/a251c42及原c1/frontend.zip、C0均不能冒充当前修复前端。保留原workspace与数据库，不删除日志/回滚业务数据或V25。
5. 使用原requestId/原choice或审批继续，核对业务执行次数和cursor；观察失败率、fallback、结果读取、重复写入及挂起数量。记录开始/结束时间。10分钟目标未做真实部署SLO演练，不能用本机测试时长代替。

P2申请必须补齐：数据治理负责人确认既有历史结果开放语义和范围；正式安全处置/豁免及分发许可、外网字体/安装遥测/原追踪审计；生产目标commit和V20–V25状态；目标网络设备/长会话性能复测（本地浏览器TTFT/长任务/堆已补齐）；接受UI额外往返代价；至少5名批准PC用户≥100轮并观察1工作日，H5单独批准；生产制品配置外置及C1运维切换演练；最后取得P2发布及投放名单审批。未批准前不启用生产按需或扩大灰度。


## Notion同步状态

2026-12-08原交付同步成功记录与后续缺陷修复最终同步失败记录应分别阅读。2026-12-09已重新读取、最小增量更新并逐页回读核验四个原任务：C0/C1已完成（本地技术范围），主任务/发布材料待验收，G01–G10生产条件仍待补证/签核。每次调用携带instructions_version="0.0.6"，准确任务入口和时间见[Notion同步记录](2026-12-08-openui-notion-sync.md)顶部。方案/代码/报告仍以仓库为准，没有创建新schema或复制整份方案。

## P2 发布准备与审批收尾（2026-12-09）

### 范围、完成项与证据复用

原P2材料收尾从 `cursor/Generative-UI-Engine` / `b34b4d610ec5d71686c2418fe7ebb338f4a54e84` 接手，形成da247ac；当时只改材料。用户随后要求直接补齐编码，从da247ac定位实际缺口并完成80a2390；当前产品实现与测试以上方后续交付和复核报告为准，下表原94/45/52等保留原阶段证据，不冒充本次全跑。既有无关未跟踪目录、脚本、数据和压缩包均保留；无依赖/配置升级、业务写入、迁移、推送或部署。

| 已完成准备 | 适用版本 / 处理 |
| --- | --- |
| P0缺陷与P1技术结论 | a251c42修复及b34b4d6记录；94前端、45定向JUnit、52不同浏览器，详见[复核报告](2026-12-08-openui-defect-recheck.md)。不重开P0/P1 |
| 真实模型/token/4KiB | 4aa6503/r3，deepseek-v4.1-flash-1017，60条合成样本、26合法UI、两端各26/26；修复包已重放60条/端。生成提示、模型链和Read Model未变，复用，不再调用provider |
| 实例/跨JVM/MySQL | 4aa6503后端；10实例恢复已在缺陷复核重跑，8 JVM/4组和24迁移/3个MySQL集成测试保留历史证据。后端产品代码相同，不重跑 |
| 浏览器与性能 | 修复包52个不同浏览器证据；TTFT和500组件性能适用4aa6503运行时/ac5f11b测试交付，不宣称a251c42重新压测。目标设备/网络/长会话仍待补 |
| 制品和证据身份 | 本阶段重新计算JAR/ZIP SHA；ZIP全部2175项与固定资产清单一致，29份修复证据逐项hash一致；JAR三个catalog和当前lock/修复源码hash一致；跨JVM、TTFT、资源JSON hash一致 |
| 操作与审批材料 | 下文配置清单、迁移顺序、关闭/恢复步骤、风险责任与G01–G10验收卡已补齐；未将外部待验收项写为通过 |

机器核验结果与24个既有迁移脚本的SHA见[发布身份清单](2026-12-09-openui-release-manifest.json)。这是文件身份检查，不是新功能/性能测试；本阶段无产品改动，未机械重跑历史全套。后续只有制品/配置/依赖变更或具体证据缺口才补对应回归。

### 正式 C1 组合与生产制品身份

本次唯一推荐的正式回滚**源码组合**为下表的修复版C1，既有本地包是技术审阅参考件。生产需从同一源码组合按现有构建流程重制无内嵌秘密的包，并把新SHA及配置版本填入G01；不得直接把本地参考包当作已批准生产制品，也不得把前后端写成同一源码提交。

| 身份 | 固定值 |
| --- | --- |
| 本地参考组合 | `C:/Users/shanH/.codex/tmp/openui-remainder-20261209/identity.json`；不覆盖历史identity；后端原JAR路径在此identity中明确引用 |
| 前端来源 | `43b61918e0ce9f4071f4c65b573206e0f0233fdf`；`frontend.zip` SHA256 `8fd6c5dd6354dcb0fed0aa5e27044e43d8252889b77b90ce8a66e8178f7204e1`；全部2175项与当前dist/固定清单逐字节核验 |
| 后端来源 | `4aa650305e9deded0895adda6a1408b55ef3d852`；复用原JAR，未重建；`app.jar` SHA256 `db5e6c8751d20f4ef9192aafe6b5866a09ef8a950e33a059346fadfd05173553` |
| 锁文件 | `frontend/package-lock.json` SHA256 `8abd622507def055577bbbdb691155e448ee5dfe1f219e7311e05ee2d73c3510` |
| 浏览器库 / 协议 | react-lang/lang-core 1.0.0、react-ui/react-headless 0.18.0；`chat-ui-v1`；模型接受metadata format=1；草稿format=3（全部模型值仅内存） |
| 当前目录 | r3 / `0b488c4c3c6e975d339412f6172567482a7683e580c3979db959c7a22a4109ef` |
| 保留历史目录 | r2 / `4c7f04ef03f6f0dd385c880ce8baecfe918b45b5a41a0960b03718450543de24`；r1 / `24c794590afeed65a164bea1b9f9a382e635c7e264678798600405f63037ac77` |
| bootstrap | `0f31a4d74de3eb1bcbe898f46e37700086d8cbd9ffda8aab40fb6702a0346d92`；与JAR manifest配套；同协议只允许向后兼容revision |
| 默认配置身份 | generation/render/interaction/PC/H5=false；mode=inline；users为空；policyRevision=disabled。生产配置另需独立版本/摘要、环境及批准记录 |
| 排除目标 | 80a2390/a251c42、C0=171bff0、旧c1/frontend.zip及e37b2e7保留历史，不能替代43b6191的当前修复前端；C0另缺新格式完整恢复 |

JAR版本名1.0-SNAPSHOT、前端package版本2.1.0-BETA1均不能唯一标识交付，必须使用源码SHA、制品SHA、目录hash和配置版本。后续源码补齐已真实重建前端，后端仍与4aa6503相同；目录/锁/默认配置未变。文档提交不会改变包身份。操作人员以`Get-FileHash -Algorithm SHA256 -LiteralPath <制品路径>`对照签核清单，核对解压静态资源清单及JAR内r1/r2/r3，不只看文件名。

### 安全、许可、网络与遥测风险处置表

审计快照为2026-12-08 `openui-delivery-20261208/audit.json`，锁文件hash仍相同。本阶段复核快照及安装源码，不重新安装/升级；17 high、6 low、0 critical是23个受影响节点（含传递影响），不是23个独立漏洞，也不是2026-12-09全树最新扫描结论。补查官方[Zod公告](https://github.com/advisories/GHSA-mrhx-c7xc-m3w5)和[launch-editor公告](https://github.com/advisories/GHSA-698v-4r3x-3vcv)，实际公告与旧快照可有修订，以发布时扫描和安全负责人可达性判断为准。

| ID / 影响 | 现有控制与不足 | 建议处置 / 发布前必须交付 / 建议责任角色 |
| --- | --- | --- |
| R01 Zod内存耗尽 | 锁定zod4.4.3、zod3别名3.25.76及多份嵌套依赖；OpenUI先限字节/AST/集合，不能证明其他CopilotKit/A2UI链均不可达 | 按锁文件逐条映射输入路径、限制与可达性；安全负责人给出修复方案或有期限/范围/补偿措施的正式豁免。未处置可利用高危阻止发布；不在本阶段升级 |
| R02 DOMPurify XSS | 锁定3.4.13；历史快照含多条hook/IN_PLACE/模板重解析风险，含[高危模板绕过](https://github.com/advisories/GHSA-hrxw-jjj6-2g2j)。OpenUI禁HTML不代表其他Markdown/富文本路径自动免疫 | 前端与安全负责人确认实际导入、选项及二次解析路径，保留复现或不可达依据；发布前处置或正式豁免，不能漏在Zod汇总里 |
| R03 Vite开发/编辑器面 | 实际锁定8.2.0（package声明范围不是安装版本）；快照含命令执行/文件读取等，部分仅特定OS/文件/编辑器条件可利用 | 生产仅发布dist，确认不运行dev/preview服务器；开发/CI限制可信代码与网络入口。安全负责人逐条接受或整改；dist不暴露Vite不能代替开发面处置 |
| R04 KaTeX信任绕过 | 锁定0.16.47；[公告](https://github.com/advisories/GHSA-238p-pmpm-9mq7)以已有原型污染为条件；快照low不等于可以忽略 | 核对数学渲染是否打包、trust选项及污染来源；安全负责人在完整清单留判断、处置/豁免日期 |
| R05 全依赖供应链 | npm快照不覆盖JAR全部依赖，也未证明最终生产包的全树漏洞状态 | 发布工程提供最终前后端SBOM/扫描及与本清单的差异；安全负责人签署无未处置可利用高危或正式例外；不把构建通过当安全通过 |
| R06 分发许可 | 安装OpenUI包MIT已核对，尚无最终全分发物NOTICE/许可证包。锁文件9个依赖缺license字段；24个MPL-2.0节点是dev构建依赖（含平台变体），不是24次独立法律结论 | 9项：@ag-ui/client、core、encoder、proto 0.0.57，@copilotkit/core、web-inspector 1.69.3，react-headless嵌套@ag-ui/core 0.0.53，format0.2.2、khroma2.1.0。按实际包内LICENSE/上游和打包范围补证；负责人审核NOTICE、修改/分发义务、字体及后端依赖。缺元数据不直接等于无许可，dev标记也不替代实际分发核对 |
| R07 外部字体 / 非宿主网络 | frontend/index.html仍连fonts.googleapis.com/fonts.gstatic.com（Manrope/Space Grotesk），泄露网络元数据且弱网可影响体验；历史浏览器证据仅证明UI增量外网请求0 | 网络/隐私负责人选择允许域名并接受数据流，或批准后续自托管/系统字体修正；最终环境记录CSP、阻断/允许下体验与请求清单。当前未改字体，不宣称全应用零外网 |
| R08 安装遥测 | lang-core/postinstall与dist/postinstall.cjs明确有PostHog安装事件，包含盐化项目ID、Node/OS/包管理器/CI元数据，服务端可见IP | 批准的安装/CI在进程作用域设OPENUI_TELEMETRY_DISABLED=1或DO_NOT_TRACK=1，保留CI配置及无遥测出站验证；不改全局环境，不把运行开关当安装开关 |
| R09 运行追踪与正文 | OpenUI Renderer的publishObservability=false已存在；原application.properties的langfuse.enabled=true；LangfuseSpanEnricher采集agent/model/tool输入输出，不能以OpenUI关闭观测推断正文不出站 | 数据/安全负责人确认Langfuse目的地、字段、脱敏、访问及保留期；未确认前批准配置应关闭langfuse.enabled或暂停生产启用。变更需记录配置版本和必要冒烟，当前未改运行配置 |
| R10 配置与参考包 | 本地参考JAR包含既有本地应用配置，只供受控审阅；外置覆盖配置并不会从JAR内删除秘密 | 发布工程从同源重制无内嵌秘密制品，走既有秘密管理，重新登记SHA并验证启动/恢复；若发现凭证曾泄露由现有流程处理，不在审批材料复制值 |

R01–R10均未获本阶段生产签核。安全豁免需具名负责人、环境/版本、原因、补偿措施、到期及复查条件；本表仅是建议处置，没有代签。后续若批准依赖/字体/追踪代码变更，只补对应回归及身份，不重建权限或服务体系。

### 目标环境配置与既有迁移操作单

以下是供获批后执行的准备清单，本阶段未访问目标数据库/生产配置。具体主机、服务管理器、制品库、发布路径与凭证引用未提供，不编造生产命令。执行人应在现有发布工单填入这些值及复核人，避免直接复制本机端口/目录。

| 配置/资源 | 目标环境必须核对并记录的值 |
| --- | --- |
| 前端静态资源 | 新前端ZIP的批准SHA/发布路径/资源清单；原子切换index与整套assets，保留旧缓存所需hash资产；不能只替换HTML或复用旧修复前ZIP |
| 后端 | JDK21及实际补丁、同源重制JAR/镜像SHA、启动命令、实例列表、外置配置引用与摘要；不直接用本地application-local.properties |
| 数据源与workspace | 数据库脱敏标识、MySQL版本/备份编号、chat.workspace绝对持久化路径/权限/现有部署访问方式；保存原SDK journal/Inbox和业务库，不把新空workspace当恢复成功 |
| 代理与会话 | /api、/agui及SSE的既有转发/超时/缓冲、/share/后端路由、HTTPS/cookie/实际登录域名；Vite server.proxy只在开发生效，不是生产反向代理配置 |
| 模型/追踪 | chat.model及provider部署版本、endpoint/秘密引用（不写明文）；langfuse.enabled和目的地/数据审批编号；改变模型/参数后补相关样本，不沿用旧质量数字放行 |
| UI策略 | chat.openui.generation-mode、generation-enabled、render-enabled、interaction-enabled、pc-enabled、h5-enabled、rollout-user-ids、policy-revision，逐项纳入版本化配置；用户ID是实际认证ID，不是姓名 |
| 原链路 | chat.read-model-v2-enabled及实际旧路径适用状态、原Skill/MCP/审批配置引用；不通过UI开关替代原数据/工具授权，不改变4096-byte/1024-codepoint窗口 |

配置初始安全模板（仅文本示例，未写入运行配置）：

```properties
chat.openui.generation-enabled=false
chat.openui.generation-mode=inline
chat.openui.render-enabled=false
chat.openui.interaction-enabled=false
chat.openui.pc-enabled=false
chat.openui.h5-enabled=false
chat.openui.rollout-user-ids=
chat.openui.policy-revision=disabled
```

后续每次策略变更换用唯一policy-revision并记录旧值、配置摘要/审批号；不要复用disabled标识来掩盖配置变化。Spring配置按既有发布/滚动重启生效，不假定有热更新；多实例必须全部核验。

迁移沿用仓库 `ag-ui/src/main/resources/db/mysql/V*.sql` 手工流程，无新增OpenUI表/迁移，也无本轮逆迁移。先由DBA在批准工单记录备份和只读结构核对结果：查询`information_schema.tables/columns/statistics`及对相关表`SHOW CREATE TABLE`，结合原迁移执行记录判断每个版本；不能只凭一个最大版本号、文件存在或假设有Flyway历史表决定重跑。应用包含部分历史schema runner，不能据此推断V20–V25会自动执行。

| 顺序 | 已有脚本 / 后置核验 | 本阶段状态 |
| --- | --- | --- |
| 0 | 核对V2–V19全部适用前置；全新库按数值顺序V2→V25（24个脚本），存量库仅执行逐项确认缺失的脚本；若已部分执行由DBA确定续行，禁止整段盲重跑 | 脚本及SHA清单已列；目标现状未知 |
| 1 | V20__chat_answer_actions.sql：chat_answer_variant、chat_answer_feedback及原唯一索引 | 待目标核验 |
| 2 | V21__chat_share.sql：chat_share、分享键/会话唯一索引 | 待目标核验 |
| 3 | V22__login_captcha_remember.sql：V5前置；auth_session.remember_me、auth_login_captcha；ALTER仅一次 | 待目标核验 |
| 4 | V23__mcp_approval_policy.sql：V14等前置；ai_mcp_tool.approval_policy、control_version及原write_flag回填。回填会影响存量策略，不可重复覆盖管理员后续设置 | 待目标核验与DBA执行批准 |
| 5 | V24__agent_skill_revision.sql：V13前置；ai_agent_skill_config、session-chat修订行 | 待目标核验 |
| 6 | V25__mcp_approval_display.sql：ai_mcp_tool.approval_display_json JSON NULL，ALTER仅一次 | 待目标核验 |
| 7 | DBA记录各脚本SHA、前后结构、耗时/结果/异常和复核人；缺列阻止新后端启动；完成后再按批准发布顺序切后端/前端并冒烟 | 未执行 |

历史隔离MySQL8.0.45 V2–V25 24/24、三组集成和真实恢复通过可以复用；不能证明目标库已应用。代码回滚保留全部既有列、数据与V25，禁止DROP/删日志/回滚业务状态。

### 获批后的发布、关闭与恢复步骤

**发布顺序：** G01–G10获相应批准 → 核对备份/持久化与迁移 → 安全部署同源重制C1后端、默认全关/inline → 原子切换修复版前端 → 核对每实例/浏览器身份与普通问答、旧历史/变体/分享、受控挂起恢复 → 先批准PC名单内渲染/必要交互、生成仍关闭 → 获准后才开生成，on-demand最后单独切换 → 执行批准观察窗口。H5保持关闭直至独立批准。本材料不授权执行这些生产步骤。

| 步骤 | 执行与验证（记录执行人、开始/结束时间、revision与证据入口） |
| --- | --- |
| Q0 故障留证 | 值班负责人记录制品/配置身份、影响用户/请求、原requestId/turnId/cursor/Skill pins和挂起数；保全SessionLog/Inbox与数据库备份引用。业务结果不因UI异常重做 |
| Q1 停止新按需接受 / 关闭生成 | generation-mode=inline停止新on-demand；需要完全停止UI生成时同批设generation-enabled=false。只改inline仍会保留获批的旧inline生成，不能称全部生成关闭；已接受轮次保留原metadata与C1恢复代码 |
| Q2 关闭交互 | interaction-enabled=false，让已显示表单停止@ToAssistant等外发；原choice/HITL独立继续。若事故涉及数据外发或重复交互，Q1/Q2/Q3应在一个紧急配置版本中同时关闭，无须等待多次重启 |
| Q3 关闭渲染 | render-enabled=false，停止新runtime加载和ToolResult回取，清相关读取缓存/取消在途并转可读Markdown。它不撤销已经下载的JS/数据，也不代替后端鉴权；必要时另走原安全应急流程 |
| Q4 生效验证 | 用既有发布工具重启/切换并确认所有实例同revision；登录批准用户与未批准用户分别GET /api/chat/ui-capabilities?channel=web-pc（H5用web-h5），核对三项false、mode=inline、openUrl=false。在线可见页面focus/visibility或30秒刷新；目标≤60秒待实测，后台/离线页不能承诺同步 |
| Q5 行为验证 | 干净浏览器普通聊天/历史fence不新增OpenUI runtime网络加载、ToolResult回取=0、UI交互外发=0；已加载页不要求“卸载已下载JS”。验证旧全文变体、可读复制/静态分享、原choice/approval；用批准的受控记录验证同requestId不重复受理、C1挂起恢复及紧急Markdown，禁止发起真实业务写入来探测 |
| Q6 代码回滚（若仍必要） | 核对批准生产C1组合SHA与配置版本，先Q1–Q3，再用现有发布系统切匹配后端/前端；保留workspace、DB、r1/r2/r3、pins/回执。复用原requestId恢复，不重发业务意图、不降到C0/旧前端。复核Q4/Q5及挂起/错误计数 |
| Q7 观察与结案 | t0=故障处置开始；记录配置部署完成、在线收敛、恢复完成各时间。10分钟端到端恢复目标需包括处置/发布/核验，不以单次本机恢复耗时替代；超时继续保持全关并升级值班负责人。保留失败样本和未恢复请求逐项处置 |
| Q8 恢复开放 | 负责人确认根因/风险已处置，核验同源C1身份和恢复队列后，按新revision先开批准PC渲染（生成/交互仍关）→验证阅读/授权→再按批准范围开交互→开inline生成验证→最后另批on-demand；恢复原批准名单，H5单独审批，重新开始批准观察窗口。任一步异常回Q1–Q3 |

### 发布验收卡与负责人决策

以下均是**未完成发布条件**；角色为建议责任分工，实际具名负责人和日期待发布工单填写。未获外部条件不阻碍本阶段材料交付，但不能勾选生产通过。

| ID / 建议负责人 | 可判定的验收与需提交证据 | 当前缺失 / 决策 |
| --- | --- | --- |
| G01 发布工程/运维 | 签定当前前端43b6191+后端4aa6503的C1组合；生成无内嵌秘密的生产JAR/ZIP/镜像，登记SHA、catalog/lock、SBOM、配置引用/摘要、环境/实例/路径；定向启动/恢复/前后端资源冒烟通过，归档可取回的回滚件 | 当前只有已核验本地参考包，生产制品和配置身份未知；负责人决定构建/交付方式，禁止直接分发参考JAR |
| G02 安全 | R01–R05逐条可达性、前后端最终扫描、处置或正式限期豁免，已知未处置可利用高危0；保留原告警/失败，不以17 high简单归零 | 安全负责人/审计条件和签核未提供 |
| G03 许可/网络/隐私 | R06–R09的实际分发LICENSE/NOTICE、9缺字段依据、MPL/字体处置、目标CSP与非宿主网络记录、CI禁安装遥测证据、Langfuse正文范围/保留期/访问批准 | 需决定字体允许/自托管及追踪关闭/受控启用；未自动更改产品 |
| G04 数据治理 | 具名确认“原会话归属下历史业务结果可读”的既有语义、生产数据种类/用户范围、分享/追踪保留和撤销边界；内部目录不作业务来源。若要求当前MCP撤权撤回全部历史，另立跨view/content/variants/share/cache设计并暂停扩大 | 未获数据治理签字；不新建ACL、不以UI开关替代权限 |
| G05 DBA/运维 | 目标库脱敏标识/MySQL版本、V2–V25逐项适用/结构/执行记录、备份和恢复责任、缺失迁移的批准执行结果；完成上述操作单 | 无目标连接/当前结构/执行窗口；本阶段未访问或修改生产库 |
| G06 性能/产品 | 批准的目标PC及拟发布H5设备/浏览器/网络/内容规模下，inline/on-demand普通首文本各≥100轮，同条件退化≤10%；UI冷≥30/热≥100、parser p95≤16ms候选及长任务/堆/结果预算记录；长会话至少覆盖拟批准观察窗口，提前确定堆/失败/fallback阈值，不事后挑样本 | 缺目标硬件/网络、长会话基线及具名接受阈值；本地性能复用但不冒充目标验收 |
| G07 运维/值班 | 用目标等价环境和获批受控请求演练Q0–Q8，覆盖各实例/旧在线页/挂起前后/原requestId；配置部署后在线可见能力≤60秒，t0起恢复≤10分钟，旧历史/原审批可用、业务重复执行0；记录时间线、失败/剩余挂起及值班联系人 | 无目标发布系统/权限/演练窗口，SLO未证；新增监控服务不在范围，复用既有日志/浏览器网络/工单 |
| G08 模型/成本负责人 | 确认部署模型仍为评测版本/参数；接受UI多一轮目录请求及历史UI p95 12107ms/费用风险，明确预算和降级阈值；模型版本变化才补相关评测 | 延迟/成本接受与预算未签，不以普通token下降92.11%推断UI费用必降 |
| G09 产品/灰度负责人 | 先批准PC≥5名具名认证用户、累计≥100轮、持续≥1工作日；记录起止时区/时间、业务范围、成功/失败/fallback/长会话/挂起、停止与恢复负责人。H5另行批准名单/设备/窗口 | 名单与起止时间未批准、观察未开始。条件满足前不安排或执行生产投放；原始数据/重复业务/权限异常任一出现立即全关，性能/失败率按事先签定阈值停投 |
| G10 发布/业务负责人 | 对G01–G09逐项证据签名/日期/结论，明确环境、前后端SHA、配置revision、PC/H5范围、C1回滚件、开关变更与停止条件；批准生产发布和生产按需分别留记录 | 本阶段仅交付可审批材料，尚无发布批准；若仅批准材料收尾，生产保持原状态 |

审批记录直接附在现有发布工单/Notion任务：`验收ID、具名负责人、证据入口、适用SHA/配置、日期、通过/拒绝/有期限例外、例外到期、下一动作`。G01–G08是投放前条件；G09需先批准计划，再在批准投放后完成观察，不能要求未授权时先做生产观察。G10可分“允许指定范围开始观察”和“观察通过后继续/扩大”两次决定，后者必须引用G09结果。H5不随PC自动放行，真实业务写入仍需具体授权。

**本阶段交付判断：** 本地可完成的P2材料、风险清单、C1身份核验、配置/迁移/回滚操作单和验收卡已完成；外部条件与签核全部保持待验收。没有因缺目标环境而停掉其他准备，也没有把准备完成写为生产发布完成。
