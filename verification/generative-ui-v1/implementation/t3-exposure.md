# T3：HTML 工具的安全展示出口

基线：`0c9d8a9ef730449854fd2015d4a41a946ec88ce4`。日期：2026-12-11。

采用本轮补充要求的低侵入出口保护：新投影在 ReadModelStore.preview 分块前摘要，覆盖 HITL decorate 后的结果；旧 rm_item/rm_change/pending 读取再次摘要并移除详情映射。Artifact 原始参数详情统一拒绝（410）。不变更 checkpoint 格式，不做历史迁移，不调用 invalidate，不删除 rm_raw/rm_head/control 或 SessionLog。旧物理块可保留，但授权展示出口不能读取它。

HtmlArtifactExposure 从协议工具名和 turn/call 配对发现保留工具，只处理结构化展示副本。参数/input/content JSON、进度、错误、HITL payload 不出网；未知工具参数先不公开；未知名称的聚合Item和旧卡片同样默认摘要，避免只过滤ToolUseBlock却遗漏原始arguments字段。恢复订阅从可信快照 seed，切换 turn/modelCallId 清未知分片状态。收据仅允许经过格式验证的 saved/id/hash/bytes；标题摘要和正文走独立授权 API。普通业务结果内的同名字符串保持。

已接入：旧快照、旧 committed SSE、旧 view 与 view/events、AGUI流式投影；v2 page/change/pending/content 走 ReadModelStore 统一边界，ToolResultResolver 复用 ThreadViewAssembler 的小收据。ChatController 同提交包含 T1 的 html_ui_version 接线一行（由主任务实现）。

验证使用 Windows / Java21 / AgentScope 2.1.0-BETA1，H2随机内存库、JUnit临时工作区、脚本模型和唯一模拟标记；不访问企业模型/共享数据库。HtmlArtifactExposureTest 覆盖失败、进度、未知片段、普通业务保真和中途恢复；HtmlArtifactRecoveryTest 对比原始参数/checkpoint/control并模拟旧展示载荷；HtmlArtifactExitTest 通过 WebTestClient HTTP 编解码查询快照及两条SSE。回归覆盖 ProjectionService/ReadModelStore/ToolResultResolver/IncrementalProjection/ToolProjection/AguiQueuedRun。

原始运行记录：t3-t9-test.log 是初次失败记录（并行Maven共享target导致类被删除，及集成期间兼容构造器空依赖）；不能作为验收通过证据。有效串行短测见 `t3-t9-final.log`：13项通过、0失败，含T3/T9新测试及两类增量投影回归。最终package汇总结果由本次 Gate 2 报告引用。

HTTP测试实际发现无名后续片段使聚合call.name暂缺时，原始Item.arguments仍可泄露；已在结构化unknown Item/card出口补齐默认摘要，保留该失败的 `t3-http-fix.log` 与修复后通过的短测记录。恢复测试另模拟HITL decorate后长payload重新污染，断言写入rm_item无源码且不生成rm_content块映射；最终package再次覆盖。

自审：只摘要展示副本；源 Msg、SessionLog、rm_raw、checkpoint/control未被改写。没有为尚不存在的历史数据问题建设迁移机制。历史旧详情失败关闭；HTML关停也保留该边界。仍需目标环境/完整产品验收，未将H2或HTTP编解码测试说成真实模型和生产安全验收。
