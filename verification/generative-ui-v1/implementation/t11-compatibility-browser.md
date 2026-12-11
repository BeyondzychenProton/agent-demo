# T11 既有浏览器链路兼容验收

环境：Windows11，Chrome158.0.8127.108，Playwright仓库锁定依赖，脚本模型ReadModelTestServer、H2临时数据库和独立工作区。没有真实模型、MCP或业务数据库，不构成真实模型功能闭环验收。

## 首轮事实（保留失败）

2026-12-11 Asia/Shanghai，运行前核对15173/18087无监听；使用默认配置启动已知脚本后端与Vite，没有复用未知服务。

```powershell
cd frontend
npm run test:e2e -- tests/e2e/readmodel.spec.ts tests/e2e/chat-share.spec.ts tests/e2e/user-message-actions.spec.ts
```

原始日志`t11-compatibility-browser.log`：5项，3通过、2失败。分享冻结/轮换/不确定响应同请求重试、窄屏会话切换、用户完整文本复制通过；未宣称全通过。

- readmodel:11找不到“展开正文”：测试seed没有turn/output最终事实。基准与当前ChatItems都明确在run/end将未确认消息归为commentary；前端过程组默认折叠，不能靠run/end推断正式最终回复。测试seed补message/assistant之后的turn/output `{message,status:"completed"}`，沿MessageSemanticsTest已有结构；没有修改生产责任边界。
- readmodel:73找不到“拒绝”：基准`0c9d8a9`的approvalPresentation.ts和当前相同，动作已为“确认执行/修改信息/放弃本次操作”；基准readmodel测试仍寻找“拒绝”。按既有契约更新测试定位为“放弃本次操作”，保留审批消失及最终结果断言，没有修改ApprovalBar或他人审批测试。
- 同时其他HTML浏览器测试清理共享test-results造成trace附件ENOENT；失败日志原样保留，不以缺失附件证明DOM结论。复验采用独立output目录。首次进程退出后确认15173/18087释放，未终止无关进程。

## 复验

修复仅涉及测试装配和过时定位；Java编译与package由集成任务串行协调。后续运行命令增加`--output=test-results/compat-v1`，避免并行结果目录碰撞。复验结果和原始证据在本文件后续追加，不覆盖首轮失败日志。

## 最终复验

初次独立输出复验5项4通过，剩余断言仍要求完成后整审批栏自动消失；基准与当前ApprovalBar均保留finished结果回执并支持用户收起。按现有契约改为验证data-state=finished、“本次操作未执行”，再点击“收起审批结果”验证隐藏，最后继续原正式完成消息断言；没有改生产组件。

最终命令：`npm run test:e2e -- tests/e2e/readmodel.spec.ts tests/e2e/chat-share.spec.ts tests/e2e/user-message-actions.spec.ts --output=test-results/compat-final`。
结果：5 passed (46.1s)，原始`t11-compatibility-final.log`。长正文/分页/虚拟窗口、窄屏/切换、审批拒绝及完成回执、分享、完整复制全部通过。复验前端口无监听，无未知服务复用。`t11-compatibility-browser-retest.log`保留此前4通过1失败的事实。

Vite记录ResizeObserver通知循环警告，未导致断言失败，保留原始输出；不将有限回归扩大为全部OpenUI/MCP/HITL矩阵或真实模型验收。所有脚本后端均为隔离H2和临时日志，测试没有真实会议写入。
