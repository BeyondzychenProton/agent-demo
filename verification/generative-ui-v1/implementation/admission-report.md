# T8 — Reporting-Endpoints 准入专项：不可认可

2026-12-11。审批基线0c9d8a9；本实验不接入正式策略。生产允许客户端集合保持为空，generation/render默认关闭。没有实现报告接收生产接口或“force supported”开关。

## 实测环境及方法

`node verification/generative-ui-v1/implementation/admission-probe.mjs`。独立loopback HTTPS随机端口、临时内存自签证书、无凭据/数据库/模型/企业数据；Chrome `158.0.8127.108`，CDP revision `5ff9b21a37fbc784561076fb23670ae4694bb605`，headless及`--ignore-certificate-errors`；禁用对照另加`--disable-features=ConnectionAllowlists`。该证书处理仅用于实验，不能替代目标可信HTTPS。

固定受控bootstrap不加载生成HTML。每个文档有随机challenge，发起固定唯一模拟URL的fetch。本次bootstrap无CSP拦截该动作，因此阻断可归因于Connection-Allowlist。设置enforce空表、Reporting-Endpoints及report-to；另测无头、Report-Only、特性禁用。各组页面启动后并行观察30秒。接收端限制16KiB，只保留判定字段/模拟标记；没有向第三方传输。

原始证据：[admission-results-2026-12-11T01-36-36-246Z.json](admission-results-2026-12-11T01-36-36-246Z.json)、[t8-probe.log](t8-probe.log)。所有组startup=true，enforce拒绝，其余三组可达。enforce原生报告约在进程开始919ms收到；这不是触发到投递的精确延迟，更不是延迟分布/SLA。

## 两个否决结果

1. **原生报告携带被阻断目标的完整模拟敏感path和query。** 实收`connection`包含`/blocked/SYNTHETIC_ADMISSION_ONLY?secret=SYNTHETIC_ADMISSION_ONLY`。目标fetch虽被阻断，报告渠道仍将该字符串送到收集器。第一方接收和收到后删除不能证明未传出。最终执行文档若继承这个报告通道，模型代码可借此导出数据；本次没有证明“探测有报告、执行无报告”同时保持同frame证明有效。
2. **challenge+type+disposition不足以证明浏览器策略。** 使用Node普通HTTPS请求向同接收端提交`application/reports+json`，附相同实时challenge、type、enforce和UA，与原生报告一样命中候选字段判定。实验receiver的`candidateAccepted`只是被测候选谓词，绝非生产授权；最终`productionAdmission:false`。HTTPS与随机challenge没有增加浏览器原生报告来源的证明。本次没有发现可由服务端核验的原生签名/attestation机制，不能用CORS、UA或fetch错误替代。

因此按计划停止条件收口，不做正常10轮重复，也不无限扩展技术选型。未执行完整跨用户/会话、过期/撤销/乱序/重放、双层实例更换继承、目标可信HTTPS矩阵；这些未测项不记通过。原始JSON的通用`unmeasured`模板末项提及“if not delivered”，本次实际已投递且带标记，以上原始`native`事实优先；脚本已修正后续运行的模板措辞，未篡改本次结果。

## 资料与源码边界

本次读取[Chrome官方指南](https://developer.chrome.com/docs/modern-web-guidance/guides/security/restrict-outbound-connections)：描述enforce/report报告及被阻断connection字段，没有提供服务端原生报告真实性证明。报告字段与本次实收一致。查阅[规范草案](https://wicg.github.io/connection-allowlists/)时页面未返回可读正文，不用其作已核实证明。

按实测revision访问`content/browser/connection_allowlist_utils.cc`及`services/network/network_context.cc`失败，未伪称完成该revision完整源码审计。计划中的HEAD和其他修订静态线索不能替代实测版本源码核验。该缺口不改变已观察到的两个否决事实。

Gate 3维持阻断；T12不部署、不启用。T2–T7/T9–T11独立隔离研发可继续。生产策略仍默认全拒绝，不能以本实验的网络阻断成功或测试装配能力替身放行。
