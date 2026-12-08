# 多 Skill 共用工具审批

用户已确认 Q1—Q9 及整体设计，并授权实施、相关测试和浏览器验证。任务与完整决策记录：[Notion 任务](https://app.notion.com/p/42f04da4121c813d94cacb12d60bc2d4)。本轮不提交、推送或部署；保留现有 OpenUI 等工作区改动。

2026-12-08 用户追加授权本地提交工作区代码，包含已完成的 OpenUI 与审批优化；临时文件、本地数据和敏感配置不纳入提交，仍不推送或部署。

## 实施结构

- `ApprovalDisplayConfig`：可选工具展示配置。首期只配置顶层 JSON Pointer 对应的中文名、顺序、空值隐藏，以及操作名称和影响提示。嵌套值整体展示，不接入表达式、任意动作和布局系统。0/false 保留，未配置的新参数自动补入。
- `ai_mcp_tool.approval_display_json`：V25 新增可空 JSON 列。工具属于既有业务配置实体，复用主键、创建/修改时间、操作者、`control_version` 和操作流水；不新建表、审计人或软删字段，也不新增没有查询依据的索引。目录同步的字段白名单不包含本地配置。需迁移目标数据库后才启用新后端，本轮仅在隔离 H2 应用迁移。
- `McpToolDialog` / `approval-display`：默认自动展示，无需逐个 Skill 配置；手动覆盖表单、布局预览和保存入口收进默认折叠的“高级展示设置（可选）”。已有自定义配置标明状态，展开查看不产生配置写入，收起保留未保存草稿并提示。沿用现有管理员鉴权、乐观锁、失败草稿与审计，支持调整字段顺序、恢复默认，远端失效字段保留并提示。展示保存与 ASK/AUTO 策略分别提交。
- `ApprovalPresentationMiddleware`：按实际 AgentScope 2.1.0-BETA1 的 `onActing` 扩展点，在权限 gate 前生成快照，覆盖应用保留命名空间中的模型 metadata，保持原调用 id/name/input/content/state。服务端快照与原 `interaction/requested.call` 同 payload 冻结并提交；不在读路径补写事实。批准后的续跑保留原快照。metadata 不进入 `McpBoundTool` 下游 arguments。
- `ApprovalPresentations`：通用字段覆盖与固定 approve/modify/abandon 动作；会议摘要继续由服务端查询事实补充，前端无会议工具名/中文字段判断。查询事实限定当前轮次和审批前已提交记录。
- `HitlService`：独立 `presentation`，动态状态和 `outcomeLabel` 与快照分开。新客户端可传固定 action，服务端从原快照恢复标准 decision/reason；旧 decision/reason 仍兼容。关键资料缺失/快照损坏在服务端阻止批准。修改与放弃沿用 reject，不改变业务对象或 SDK turn。
- 派生格式：`ChatItems.CHECKPOINT_FORMAT=5`、`DisplayViewStore.FORMAT=4`，确保已有水位未变化的缓存也重建。原始执行历史不回写。

## 兼容与状态

快照保存来源、工具稳定身份、配置版本、字段/来源引用、关键资料限制与动作文案。后续配置或查询不改旧审批。旧记录无快照时明确 `legacy-reconstructed`，按历史调用/查询还原，不使用当前配置；新格式请求快照丢失或损坏不得退回可批准的旧模式。

审批卡只渲染服务端结构，保留输入框上方卡片、收起/定位和最旧待答队列。答复已接收、批准、工具 completed 和业务成功分开；没有可靠业务适配时显示“调用已结束，结果见记录”。会议只根据明确 CREATED/CANCELLED/VERIFIED 事实显示对应业务结果。

用户后续明确简化卡片：移除卡内“查看执行详情”（工具名与原始参数）和“根据历史调用与查询事实还原”文案。来源标识仍保留在数据中，兼容恢复、冻结参数及后端审批限制不变；状态核对与同一决定重试仅在提交后有状态提示时显示，普通待审批卡只保留业务内容和操作。

输入框上方不再重复展示提交中、等待回复、待确认或会话处理中的彩色流程提示；提交失败/结果不确定时保留普通文字颜色的错误说明和原重试入口。输入禁用和发送控制保持原约束。

## 验证入口

- 后端：`ApprovalPresentationTest`、`McpApprovalDisplayTest`、`MeetingApprovalSummaryTest`、`HitlIntegrationTest`、`McpApprovalPolicyTest`；并回归 `OpenUiTurnTest`、`ToolResultResolverTest`、`ChatShareTest`。
- 前端：`npm test`、`npm run build`。
- 浏览器：`npx playwright test --config playwright.approval.config.ts --reporter=line`，独立 18091/15179，使用受控模型、临时工作区和 H2；覆盖通用卡片、取消摘要、配置管理、主题、业务选择及既有 OpenUI。对外字体加载可能耗尽 45 秒整例预算，该隔离配置使用 90 秒；业务等待断言和提交超时规则保持原值。
- 必查：伪造 metadata、配置变更与重启/缓存重建、参数隔离、关键资料后端拦截、同请求重试、修改/放弃无原工具写入、准备失败不发布可批准请求、并发配置冲突与审计回滚。

实际执行结果与范围见 Notion 任务及本地测试报告，不把未运行的检查写成通过。初期隔离测试不操作现有预约，也不连接真实 OA 或邮件服务。2026-12-07 后续获用户明确授权在本地真实页面完成一笔新建预约 379 的 CREATED → VERIFIED → CANCELLED 闭环；取消后同日有效列表仅剩原预约 378，379 已清理。现场待审批页面亦确认卡内详情、来源文案和输入框上方流程红字均已移除。此项不代表新版后端快照链路已在本地运行进程启用。
