# P5 OpenUI 表单与独立动作隔离验收

## 运行条件

沿用 [P4 的数据库和输入开关](P4-业务选择与信息补充迁移及验收.md)，本阶段没有新增 SQL。保持 `chat.inputs.enabled` 默认关闭。仅在隔离环境打开，并为测试账号开启相应 PC 或 H5 目录、渲染和交互权限。

后端运行环境需要 Node.js 和安装了锁定依赖的 frontend 目录。本次使用 Node.js 24.14.0。Java 从仓库根目录或 ag-ui 启动时默认定位 [解析脚本](../../../frontend/scripts/parse-cards.mjs)，其他目录通过 JVM 参数 `-Dchat.openui.parser=绝对路径` 指向同一可信脚本。脚本依赖同目录的 card-schemas.json、前端源码中的 Markdown 和策略模块及 node_modules。只复制 Java 包无法启用登记。更新前端依赖或目录后运行 `npm run openui:prompt` 和 `npm run openui:check`。r1 至 r5 使用关闭 allowOther 的结构，r6 和当前内联使用现行结构。

## 识别与受理

- 服务端只处理开启新输入协议后有渠道记录、目录可验证、最终完成的原回答。按需目录还需本轮实际装载回执。用官方 lang-core 和共用校验提取顶层已闭合的代码块。未能确定归属时保留只读展示。
- 节点身份绑定会话、消息、轮次、完整回答摘要、块位置及摘要、节点和 schema。浏览器标注同名表单与发送按钮，按原卡版本提交。登记与受理复用 P4 的唯一约束、事务、队列和授权详情。表单内按钮共享机会，外部按钮独立。动态字段名、重复引用、未知规则和任意 context 不开放。表单内发送兼容空对象或仅有本表单字段与固定“已提交”占位的对象。忽略这些占位，按原控件取值。独立动作仍按原规则验证。
- 支持受限的输入、文本域、日期、选择、单复选、滑块、Chips 及兼容会议组件。采购样例限定起始 5、每次增加 1、单价 10，服务端按 5 至 1000 的整数范围校验并复算合计。可验证是否满足约束，无法从最终值证明用户在本地点击的次数。此处不产生真实订单或预约。
- 草稿和待核对请求仅驻留页面内存，按唯一卡片和来源版本区分，退出或更换账号清理。受理后由授权详情替换对应控件。浏览器刷新不恢复未提交值。未能确定响应时先查原卡。
- 完整值保存在 chat_input.card_response。模型只收到原动作说明和服务端允许的办理条件，如周期、数量和时间。活动偏好新增短主题和人数，使用原卡字段名、标签、控件类型和内容联合校验。推荐 theme（活动主题）、attendeeCount（人数）。未列入条件的备注等仅保留在详情。输入协议启用时关闭 Agent 日志正文和追踪中间件。Langfuse 内容扩展另对含卡片元数据的上下文停止采集。

## 验证范围

在隔离 H2、脚本模型和 Chromium 下验证。测试身份由本地服务固定，重开浏览器上下文覆盖无本地缓存的同账号读取。未连接真实身份提供方、外部模型、业务写工具或 Langfuse 服务。未做生产发布或 P6 组合验收。

## 2027-01-01 复核结果

| 验证 | 结果 |
| --- | --- |
| 后端定向回归 | 52 项中 51 项通过，未开启 p1.history 的历史压力用例跳过，失败和错误均为 0。包括同表单双按钮并发、幂等重试、越界数量、错误合计、跨卡动作和历史目录恢复 |
| 前端 OpenUI 单测 | 55 项通过。官方目录 r5、r6 与服务端脚本对照，同块重复引用不授权，修改单价的公式不授权 |
| PC 和 H5 隔离端到端 | 2 项通过。先填写同名同字段的相邻表单，追加普通消息、切会话后再提交，首次答复截断响应后查回。复用旧页面参数竞争返回 409。采购、Portal 和会议共四次受理，先等四个摘要抵达，再刷新并滚回原消息核对详情。新浏览器上下文复查同一身份的长备注 |
| OpenUI 定向浏览器回归 | 10 项通过。P0 同块同名表单已移除预期失败。含拦截接口的统计周期多次预览与外部重置、兼容会议、Portal、重复发送、重试和手贴 JSON |
| 构建和目录 | openui:prompt 已生成解析 schema，openui:check、TypeScript 和 Vite 构建通过。保留大分块提示 |

合成备注在授权详情取回。脚本模型、Inbox、SessionLog 全事件（含检查点）、读模型页、分享快照、错误提示、实际浏览器 SSE 和摘要未检出该标记。另用内存 Span 测试携带卡片元数据的模型历史、工具参数、增量与结果，不写入 Langfuse 的内容属性。未做外部采集端、公开分享站点和生产日志系统验收。

首次并行回归中业务卡队列等待超时，分开复跑通过。展示早于卡片登记时前端限次补查，后端解析超时保留补登记机会。浏览器用例分开检查受理、投影抵达和虚拟行重新挂载。

### 复现

在 ag-ui 运行，浏览器套件需要先生成测试类路径。

```powershell
mvn -o "-Dtest=BusinessCardTest,OpenUiTurnTest,OpenUiCatalogRecoveryTest,UiSubmissionReceiptTest,LangfuseSpanEnricherTest,InputQueueTest,ProjectionServiceTest,ChatShareTest" test
mvn -o test-compile dependency:build-classpath "-Dmdep.outputFile=target/test-classpath.txt" "-DincludeScope=test"
```

在 frontend 运行。

```powershell
node --import ./tests/resolve-ts.mjs --experimental-strip-types --test --test-concurrency=2 tests/openui*.test.ts
npm run build
npm run test:e2e -- --config=playwright.inputs.config.ts -g "P5"
npm run test:e2e -- --config=playwright.openui.config.ts "openui-(shared|submission|meeting|portals).spec.ts" -g "P5 统计|P0 对照|H5窄屏下拉|同帧重复提交|用户手工粘贴|采购测算|网络不确定重试|历史表单不可" --timeout=120000
```
