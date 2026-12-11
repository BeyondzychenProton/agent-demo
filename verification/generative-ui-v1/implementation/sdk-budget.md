# T4 SDK 预算接缝
基线 0c9d8a9，SDK agentscope-core 2.1.0-BETA1，本机同版本 sources.jar 核验 Model.stream、GenerateOptions.mergeOptions、ToolCallsAccumulator、ModelCallInput。
局部 Model 适配对整个HTML轮次统计 UTF-8 编码的 chunk content（包含未知工具名/交错及转义），320KiB达到即向下游报受控错误并取消上游；单次请求maxTokens或maxCompletionTokens限制16384，双字段冲突拒绝。不改变业务审批取消路径。
`HtmlArtifactBudgetTest` 2项通过，见 integration-first.log。持续同步测试流在预算chunk取消，未继续到10000chunk；大chunk无下游成功。阈值包含序列化开销，因此保存上限不等同实际可生成大小。
边界：单个提供方chunk可能先在SessionModels记录，再经过此适配；这不是网络入站硬内存配额。不宣称真实提供方取消/内存峰值已验证。生产准入仍为空，不开放生成。
T5集成测试追加实际Harness超额流Run收口验证，结果见最终全量测试原始日志。真实模型请求参数/取消和日志写放大仍是Gate2必需证据。
自审：不修改SDK、不用工具schema限长冒充流控制、不提高预算、不在错误中回显源码。独立审查发现双token字段冲突，已默认拒绝。
