# T5 工具与上下文闭环

审批基线0c9d8a9。专用save_html_artifact挂现有Toolkit；保留名冲突启动失败，无通用文件/Shell。身份/run/call从RuntimeContext取得，工具权限检查及执行时复核，缺上下文拒绝。三字段schema及服务端字节/长度校验；安全失败仅固定原因，不返回正文/堆栈。

onAgent固定轮次State，恢复读取已接受metadata；onModelCall始终压缩有真实终结结果配对的HTML调用副本，即使HTML关闭。顺序配对且绑定具体对象，重复call id不跨业务工具/未完成调用；RUNNING保留恢复参数。保留小收据和reference，原Msg/日志保持原文。OpenUI仅调整自身不可用措辞。

已实跑：submit→Harness→权限→工具→不可变文件→下一次模型调用→最终Directive，保存一次、后续请求无唯一源码标记。另实际Harness超额流79chunk后上游取消且Run failed，无产物；结果见backend-all-tests.log的HTML_BUDGET和最终backend-package.log。脚本模型/H2/临时工作区，不能替代真实模型。

独立审查修正了重复ID配对、RUNNING及双token字段冲突，补回归断言。缺目录的旧测试构造器仍安全禁用HTML；生产读取与写入复用同一服务Bean/锁。前端能力撤销清在途读取，恢复不新增服务端写入。

真实提供方请求参数/取消延迟/内存峰值、真实自主选择HTML的矩阵尚未验证。生产准入为空，无任何测试绕过配置进入生产装配。
