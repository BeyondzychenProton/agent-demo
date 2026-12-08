import type { ApprovalPresentation, HitlBlock } from "@/types/chat";

/** 旧服务/历史记录的明确降级，不按工具名猜测业务。 */
export function approvalPresentation(hitl?: HitlBlock): ApprovalPresentation | undefined {
  if (!hitl) return undefined;
  if (hitl.presentation) return hitl.presentation;
  const payload = hitl.payload as { approvalSummary?: Record<string, string>; approvalSummaryIncomplete?: boolean } | undefined;
  return {
    schemaVersion: 1, origin: "legacy-reconstructed", toolCallId: hitl.requestId, turnId: "",
    toolIdentity: {}, configVersion: 0, operationName: "执行操作", impactText: "",
    fields: Object.entries(payload?.approvalSummary ?? {}).map(([label, value]) => ({ key: label, label, displayValue: value, coveredArgumentPaths: [], sourceRefs: [] })),
    approvalBlocked: payload?.approvalSummaryIncomplete === true,
    missingDetails: payload?.approvalSummaryIncomplete ? ["关键资料不足，请先补齐信息"] : [],
    actions: [
      { id: "approve", label: "确认执行", decision: "approve", reason: "" },
      { id: "modify", label: "修改信息", decision: "reject", reason: "用户要求修改本次操作，请询问修改内容并等待补充。" },
      { id: "abandon", label: "放弃本次操作", decision: "reject", reason: "用户放弃本次操作，请结束办理，不再申请执行。" },
    ],
  };
}
