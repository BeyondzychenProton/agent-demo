# OpenUI 缺陷修复与既有 P1 复核

日期：2026-12-08（Asia/Shanghai）。本轮授权仅修复、回归、复核、记录、Notion 同步和本地提交。无推送、部署、生产按需启用、灰度扩大、真实 OA 或业务库操作。

## 基线与初始清单

实际分支 `cursor/Generative-UI-Engine`；开工 HEAD `ac5f11ba427118385c1267ebb5e42c04f7c5c88c`，无已跟踪差异；原无关未跟踪文件和数据全部保留。原设计 e37b2e7、C0 171bff0、C1 后端/原前端 4aa6503 均保留为历史身份；没有切换或重置。

已阅读实施方案、验收报告、Notion 同步记录，按 §6.2、6.5、10–13.2及正式附条件审批核对。先将既有实现分为以下四类，再补实际缺口：

| 分类 | 开始复核时的项目 | 本次处理 |
| --- | --- | --- |
| 已实现 | loader、bootstrap、不可变目录、接受元数据、模型请求副本压缩、恢复与展示门禁 | 核对 owning source 和定向测试，不重复实现 |
| 已验证（历史） | 225 JUnit、82前端、74浏览器；模型60条、跨JVM4组和性能 | 保留适用commit/分母；不计作本轮全部重跑 |
| 证据不足 | 当前修复包身份、修复后敏感值/并发在途预算及当前前端展示 | 先失败回归，再修复、浏览器验证、真实重建与包逐项验证 |
| 确有缺陷 | 模型字段名充当草稿许可；并发在途字节遗漏，JSON失败计费泄漏 | 原位最小修复；不以历史通过覆盖 |

## 缺陷一：草稿

`drafts.ts` 原 persistentFields 仅按 subject/keyword 等名字和敏感词过滤。合法 Form 的这些名字仍可承载合成口令或邮箱；模型字段名、标签、formName都不是可信场景契约。当前没有宿主批准的场景/字段政策，因此不新增策略框架，全部模型表单值默认仅有界内存。format=3只存 source 身份摘要、过期时间和 submitted 标记，不存字段、完整 DSL 或结果。摘要和 submitted 都不是授权或服务端收据。

读取/写入前仅扫描 `session-chat.openui.`；旧format=2剥除所有字段，不恢复或迁移其原值。合法摘要/TTL/提交标记可以保留；无效或过期记录删除。不会清登录、pending submission、HTTP回执或源SessionLog。namespace外的key拒绝读写。存储异常仍可使用有界内存。

兼容性取舍：普通表单字段也不跨刷新恢复，而是回到 DSL 中的默认值；虚拟行卸载/重挂和流式追加仍可用内存草稿。模型默认值本来就是回答的一部分，不把它当恢复的用户输入。退出/换账号沿用原清理。原提交锁、已提交只读、同requestId不确定回执重试保持。

## 缺陷二：结果读取预算

`resultReads.ts` 原 g.bytes 只累计完成结果，每个流检查时看不到其他在途响应；两份合法约1.2MB中文JSON可同时完成至约2.4MB。原实现还在 JSON.parse 前加缓存计数，非法JSON不能释放。

现沿用原所有groups合计2MiB作用域，在每个chunk解码前同步检查并预留到g.bytes；成功解析直接保留占用，失败/超限/网络/非法JSON释放本响应预留。dispose清计数、abort活动流并拒绝队列；旧请求通过disposed检查不能写入替代组。访问时清理过期组；不创建后台服务。保留同源Promise去重、每组两并发/四来源、原账号会话key与取消语义。没有提高预算、串行化所有读取、重执行业务工具或修改服务端授权。

## 本次测试

先新增 `frontend/tests/openuiRuntimeFix.test.ts`，在旧源码运行10项：5失败/5通过。失败对应通用字段泄漏、旧format=2恢复、同组/跨组交错在途突破预算、非法JSON预算未释放。原始日志 `frontend/openui-fix-red.log`。随后增加超限流取消、已缓存占用、活动/排队取消与旧请求隔离，最终新增12项。全部数据为合成数据，使用内存Response和受控后端，不接真实OA。

最终执行结果与制品身份见文末交付补录；历史225/82/74及上一轮35 JUnit/9浏览器是不同范围的既有记录，不冒充本次执行。

## 既有 P1 源码与验收复核

| 项目 | owning source / 当前证据 | 结论 |
| --- | --- | --- |
| 内部只读loader、固定无参、精简bootstrap、manifest | OpenUiCatalogTool / OpenUiPolicy / OpenUiCatalogTest / 资产检查 | 已实现；不注册MCP、不触发业务审批，名称冲突拒绝 |
| 显式Skill过滤、快照、当前权限 | ChatSessions装配与submit；SkillApprovalVersionTest、ChatSessionsSkillWiringTest | 不改SkillFilter.only、pins、MCP授权；本次定向回归 |
| 同requestId、并发去重、补载、原生压缩与Markdown | CatalogState同步load/observe；CatalogTest和RecoveryTest | 一次全文；最多一次补载；失败降级；无业务重放 |
| 模型副本与混合结果 | onModelCall新ModelCallInput/withContent；CatalogTest | 原messages/SessionLog和业务结果不改，options/model保持 |
| Web出口仅摘要及不可引用 | OpenUiCatalogExposure、ChatController snapshot/raw/view SSE、AguiEventProjection、ThreadViewAssembler、ReadModelController、ToolResultResolver、AnswerActionServiceImpl | 精确工具身份隔离，详情无全文，ToolResult拒绝；分享静态，源日志保留 |
| 关闭新接受后的完整恢复 | RecoveryTest 10例：真实FS Inbox/SessionLog、关闭实例、新实例inline恢复 | 本次实际重跑通过；同requestId/turnId/pins及业务0/1计数保持 |
| 旧目录、缺文件/hash、紧急开关 | 同组恢复与Policy测试 | 本次重跑；没有以仅解码代替恢复 |
| 4KiB、完整变体、流式、复制/重写/分享 | ReadModelStoreTest、ChatShareTest、SharedPageSecurityTest、OpenUI浏览器、生产构建样本重放 | 门禁仍是4096-byte/1024-codepoint；不自动取全文 |
| 模型/token统计 | 本地 model-r3/model-final.jsonl 60条及token-probe.json/validation.json | 核对原始记录与分母，未重新调用真实模型 |
| 跨进程与MySQL | 历史process-recovery/report.json 4组有不同PID、journal路径；历史jar/hash核验一致 | 本轮不启动MySQL、不重跑跨JVM；后端产品源码无变更，复用已标明版本证据 |
| 性能与安全门槛 | 历史TTFT/资源JSON与identity SHA一致 | 未重跑外网模型/200轮TTFT/长会话，不声称修复包有新的性能数值或生产安全放行 |

历史模型为deepseek-v4.1-flash-1017，temperature=0、max_tokens=6000，非流式，60个合成场景。适宜UI19/20；普通20/20无loader；合法UI26个，每端26/26显示、原正文0/60截断。显式Skill10个是合成提示，真实Skill装配由JUnit另证；故障10个是受控协议。保留r1/r2失败和r3网络重试，不删失败子集。原usage base40、bootstrap+schema423，新增383；全文r3为5907、旧inline9275。普通20条total15194对192664降92.11%，cached已包含于prompt，不重复累加或推断账单。

历史性能适用4aa6503运行时代码及ac5f11b测试交付：受控浏览器inline/on-demand各100轮，p95 1910.64/1916.37ms（+0.30%）；冷30、热100、parser100、500组件100次更新的边界保持原报告。不是本轮修复的新增性能验收；目标环境、长会话和运维10分钟SLO仍证据不足。

## 未释放门槛

P2生产发布另批；数据治理负责人确认历史结果开放语义/生产范围；正式安全处置或豁免、分发许可、字体/安装遥测/原追踪审计；生产目标commit和V20–V25状态；目标设备网络/长会话性能、UI额外往返费用接受；至少5名批准PC用户≥100轮并观察1工作日，H5独立批准；生产配置外置与C1运维切换演练。历史audit17 high/6 low未在本次重扫或清零，不视作生产安全通过。

## 最终执行结果与交付

本次 P0/P1 **本地技术范围复核通过**：两处已复现缺陷已修复，新增失败回归收敛，既有P1实现、持久化实例恢复、4KiB门禁与交互链未发现新的阻塞缺陷。此结论复用已标版本的历史模型/跨JVM/性能证据，不等于重新执行所有历史验收或放行生产P2。

| 本次执行 | 结果与证据 |
| --- | --- |
| 前端全部单测 | 94个不同用例通过（原82+新增12），失败/跳过0；最终全套94日志 `openui-fix-unit-final.log`，随后仅将新用例夹具改为官方Form完整Buttons形态，12/12定向复验 `openui-fix-green-final.log` |
| 资产/TypeScript/生产构建 | `npm run build`含prebuild资产检查通过，`openui-fix-build-final.log`；保留大chunk警告。入口依赖无升级；最终OpenUIReply gzip597.66kB，不用包尺寸冒充延迟 |
| 定向JUnit | 45/45，0失败/错误/跳过；Catalog5、Recovery10、Policy4、Turn3、ToolResult3、SkillWiring2、SkillApproval10、ChatShare3、SharedPage1、ReadModelStore4；`ag-ui/openui-fix-junit.log`及新包evidence/junit-current.json |
| 主浏览器 | 47个不同用例最终通过：首轮41通过/6失败；其中4项旧刷新恢复断言已按安全取舍改为DSL默认值，6项复验4通过/2夹具仍失败；修正官方Form的Buttons夹具后2/2通过。分别见 `openui-fix-browser.log`、`openui-fix-browser-retest.log`、`openui-fix-browser-final.log`。包含离屏内存、存储失败登录、已提交只读、旧format2剥值/保留提交标记、原requestId刷新重试、流式/完整变体/复制/分享/8开关组合及真实合成口令/邮箱输入 |
| 按需PC/H5 | 2个不同用例最终通过；首次H5通过、PC动态import加载失败（保留该失败，未据此改产品规则），单独PC复跑通过。`openui-fix-catalog-browser.log`及`openui-fix-catalog-retest.log` |
| 生产资产模型输出重放 | 3个不同用例最终通过，PC/H5各60条历史Java投影及3个来源在两端展示；初次PC因同时重建dist导致HTTP导航失败，已停止构建后单独PC复验通过；H5和来源用例通过。`openui-fix-evaluation.log`与`openui-fix-evaluation-retest.log`。本轮只重放既有输出，不调用provider；每端合法UI26/26展示、0/60原文截断，ToolResult合成来源3/3每端可见 |
| 汇总 | 浏览器47+2+3=52个不同用例，重复复验不累加；不把首轮失败抹成一次全绿 |
| 未执行 | 全套225 JUnit、全部历史74浏览器、真实模型/API/token重新采样、MySQL迁移/跨JVM重启、200轮TTFT/500组件性能、生产/真实OA；它们保持历史或生产待测标记 |

运行时代码提交 `a251c42173952aaef77838668a6f6bade72a4e89`。本次6个代码/测试文件，提交前diff格式检查通过；按precommit-java-conventions核对，无Java产品/测试差异。正式资料另作本地记录提交，不混入未跟踪数据/敏感配置。未推送。

新交付目录 `C:/Users/shanH/.codex/tmp/openui-delivery-20261208/c1-fix-a251c42/`：

- `frontend.zip`是本次真实生产构建重新打包，SHA256 `71fdc9b836eaf5403253f0cc7630c29da75779f841b6cc194227c1f928cfc104`。2175项逐个验证文件名与解压字节等于frontend/dist；`frontend-assets-sha256.json`另存每项hash。
- 后端产品源码与4aa6503完全相同，明确复用原C1 `app.jar`，没有虚称后端重建；SHA256 `db5e6c8751d20f4ef9192aafe6b5866a09ef8a950e33a059346fadfd05173553`。该后端不能搭配旧frontend.zip声称包含本轮修复。
- `identity.json`分别记录frontendSourceCommit=a251c42、backendSourceCommit=4aa6503、backendRebuilt=false、lock/catalog/hash、2175项验证及默认disabled/inline。原c0/c1目录和identity不覆盖；两份旧前端包含已知缺陷，仅作历史，不再声称安全修复版或推荐回滚组合。
- 默认generation/render/interaction关闭、generation-mode=inline、policyRevision=disabled；未编辑应用配置。历史源journal与证据索引保留。新包仅供本地技术审阅，生产配置外置及安全/许可门槛继续生效。
- 新包evidence保留本次失败/通过日志、45项Surefire报告、当前恢复JSONL、当前PC/H5逐条重放结果和hash索引。历史跨JVM报告hash `2957f88f28632e2c51c380eb5411a7c9fc01dfe0b7c9fda45354cbdf0e314b3f`、TTFT `ceabab013f307644cf404cde6913844dbdc56d3d34f6c8e03c3eb4dd6a1c758c`、资源 `5ebc22ec50483f71774e627e28926ca3b7e24b533f389c701ec67f9d8d635244`及原JAR/ZIP均实际核验与旧identity一致；真实性核对不等于重新执行。

## Notion 核验与未保存项

2026-12-08历史：本轮开工已保存并读回主任务进行中/C0进行中/C1待验收，发布仍待验收；四页错误本地Markdown域名链接已修复并读回。最终重读发生连续Transport/HTTP request failed，当时最终C0/C1完成与主任务待验收摘要尚未保存，不能把当时目标状态写为已核验。

2026-12-09补正：P2材料收尾时连接恢复，重新读四页后增量补写并逐页fetch核验，当前C0/C1已完成（本地技术范围），主任务/发布材料待验收；生产门槛保留未完成。旧失败稿已解决，不再重放。准确任务ID与本次结果见[Notion同步记录顶部](2026-12-08-openui-notion-sync.md)。P2制品/风险/操作与负责人验收项统一见[验收报告P2章节](2026-12-08-openui-acceptance.md#p2-发布准备与审批收尾2026-12-09)，未重跑本报告的测试。

## 后续本地编码补齐（2026-12-09，当前实现）

用户要求从方案和源码定位真正未完成的编码，从da247ac继续。源码提交`80a23907a2685d6be808bff12baca58fa4386ac8`，3个产品文件及3个测试文件；后端、目录/提示资产、锁和配置无变化。既有P1功能复用，旧草稿迁移提示未作为前置。

| 方案要求 / 真实缺口 | 修复与边界 |
| --- | --- |
| §6.2/6.3派生集合预算 | 官方Slider会按min/max/step创建离散选项和刻度；原policy只数DSL字面量，百万选项短程序可通过。现在要求范围/步长为有效固定数值字面量，离散选项≤1000，默认/绑定值1–2个且在范围内；超限先于官方Renderer拒绝 |
| §6.1/6.2所有控件只读 | 原fieldset和click拦截挡不住Radix滑块ArrowRight，浏览器实测关闭interaction后5→6。共享包装增加只读keydown（Tab除外）和pointerdown拦截；不重写官方控件，不影响只读结果翻页 |
| §6.2输入规则准入 | maxLength=-1会在DOM属性赋值抛IndexSizeError；负数/非整数/动态长度规则在Input准入阶段拒绝，命名规则对象同样检查；合法minLength/maxLength保留 |
| §6.5内存草稿 | 原cleanState丢弃所有数组，Slider/Chips状态离屏重挂后丢失。现仅保留有界标量数组，继续200节点/32KiB和禁状态引用等原限制；不接受嵌套/非有限/对象数组，不把失败的部分选择伪装为完整选择。官方useStateField的componentType自有键即使为undefined仍在内存保留，使恢复后动作提交字段值而非value包装对象 |
| §6.5 TTL | 原memory优先返回绕过24h存储期限；现每次读写清到期内存，存储不可用也执行，恢复时沿用原expires，保持最大80条。全部模型字段仍仅内存，format3仍只含身份摘要/TTL/submitted，不改原requestId/提交锁/回执 |

验证及失败记录：

- 首次两文件单测22项，19通过/3失败，分别复现Slider派生预算、数组草稿、内存TTL。补边界和真实字段封装用例后，相关5文件最终40/40，失败/跳过0；`frontend/openui-local-gaps-regression-final.log`。
- 首次两个浏览器用例：一个因新夹具将Chips option误写为button超时（已纠正）；另一个确实复现只读键盘滑块5→6。保留`openui-local-gaps-red.log`，不把夹具失败记成产品缺陷。
- 随后共享浏览器套件30项29通过/1失败；该失败确认了官方useStateField的undefined componentType键在内存清理后丢失、导致恢复后发送`{value:[6]}`而非`[6]`，已原位修复。`openui-local-gaps-browser.log`保留首次结果。
- 额外非法长度规则浏览器复现IndexSizeError及未提交，日志`openui-local-input-red.log`；最终改为挂载前安全降级，未放宽校验。
- 最后仅复验6项：会议表单、历史结果翻页、输入上限/外发安全、滑块与多选真实卸载/重挂/原动作提交及刷新默认值、交互关闭后的键盘、非法规则降级，6/6通过；`openui-local-gaps-browser-final.log`。前后去重31个浏览器用例最终通过，重复不累加，未声称最后一次跑全套31项。
- `npm run build`含资产检查/TypeScript/生产构建通过，日志`openui-local-gaps-build-final.log`，保留大chunk警告。只在产品变更后重建，无依赖安装/升级。
- 当前policy/官方parser对复制到新交付目录的旧60条模型投影重放，26/26原合法UI保留、原截断0/60；`openui-local-gaps-model-replay.log`及`model-validation.json`。脚本只改副本，历史原始证据未动，未调用模型provider，不把其Node计时当新浏览器性能结论。
- 未重跑后端225/45 JUnit、真实provider/token、MySQL/跨JVM、浏览器性能/目标SLO；后端和相关链路未变，原证据按4aa6503/ac5f11b适用范围复用。

当前前端已真实重建，准确ZIP/源码、后端复用和证据SHA见[更新后的发布身份清单](2026-12-09-openui-release-manifest.json)；a251c42包保持历史，不能冒充本次新修复。既有安全/许可/数据/目标环境/观察/P2发布条件未因此通过。未推送、部署、真实业务写入或生产变更。

## 再次核对剩余编码项（2026-12-09，当前43b6191）

从61eefa0继续，源码`43b61918e0ce9f4071f4c65b573206e0f0233fdf`补齐：回答/变体版本与卸载时的结果读取取消和组级缓存清理；9个带规则控件的统一长度准入；官方DatePicker单日/区间的内存恢复与日期提交。具体契约、owning source及完整已完成矩阵见[实施方案§19](../plans/2026-12-08-smart-brain-openui-implementation.md#19-剩余编码项复核与完成范围2026-12-09当前)。

生命周期由整条回答拥有，所有块共享同组；清理指定组保留其他回答，原全会话/账号清理仍可用。StrictMode同组effect重放在微任务内辨别，不误取消活跃共享读取；真正替换或变成原始预览时仍清理。没有新增订阅服务或重跑业务工具。日期只在表单边界转YYYY-MM-DD，保留用户选中的浏览器本地日历日，不做UTC偏移；区间为from/to，清空值为null，context仍拒绝Date及非JSON；仍检查200字段/8层/8000字符/32KiB和自定义序列化，草稿仍不写模型字段值到存储。

| 本次执行 | 实际结果 / 原始入口 |
| --- | --- |
| 新失败回归 | 两个文件30项中26通过/4失败：控件规则、按组清理、Date草稿与Date提交。`frontend/openui-remainder-red.log`，后续保留失败不删 |
| 最终相关单测 | 5个OpenUI测试文件44/44，0失败/跳过；`openui-remainder-unit-final.log`，覆盖新边界及原请求/来源/预算/账号/草稿 |
| 首次新浏览器 | 5项3通过/2失败：TextArea与两个日期流程通过；结果请求用例发现新清理逻辑在StrictMode重放时导致4次开始而非2次，已修复。最初remove夹具尚未走到移除步骤；最终改为预览降级造成真实组件卸载，避免将增量merge当删除。保留`openui-remainder-browser-first.log` |
| 最终共享浏览器 | 整套36/36，0失败/跳过；`openui-remainder-browser-final.log`。包括回答版本替换、预览导致卸载各自取消旧请求且另一个回答仍完成；DatePicker单日/区间实际点击、重挂、可见表单提交且日期不落盘；原PC/H5、变体/流式/复制、结果分页/去重/预算、8开关和冻结重试 |
| 资产/类型/构建 | `npm run build`通过，含openui:check和tsc；`openui-remainder-build-final.log`。保留大chunk警告，没有依赖升级或运行配置变更 |
| 旧模型输出重放 | 在新目录副本重放60条，26个原合法UI保留、截断0/60；`openui-remainder-model-replay.log`及model-validation.json。未调用provider，不改变历史原始记录，不将Node计时当浏览器性能验收 |
| 未重跑 | 后端JUnit/MySQL/跨JVM与性能；后端产品源码相对4aa6503无变化，继续按原报告版本复用；未执行目标环境或真实业务操作 |

新本地交付`C:/Users/shanH/.codex/tmp/openui-remainder-20261209/identity.json`固定前端43b6191，重新构建ZIP SHA256 `8fd6c5dd6354dcb0fed0aa5e27044e43d8252889b77b90ce8a66e8178f7204e1`，2175项逐项核验；后端明确复用4aa6503及原JAR `db5e6c8751d20f4ef9192aafe6b5866a09ef8a950e33a059346fadfd05173553`，未重建。80a2390/a251c42包保留历史，不冒充当前全部修复；当前正式组合与生产净化要求见发布清单/验收报告。

本轮对照范围内没有再确认其他未实现功能；已完成范围详列方案§19。仅剩G01–G10外部发布验收/签核，尚无依据勾选通过。没有推送、部署、生产按需/扩大灰度、业务写入、新表/服务/权限；原无关未跟踪内容全部保留。
