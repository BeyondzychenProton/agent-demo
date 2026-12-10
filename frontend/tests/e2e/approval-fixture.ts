import type { ApprovalPresentation } from "../../src/types/chat";

export function presentation(values: Record<string, string>, kind: "booking" | "cancel" | "generic" = "generic", blocked = false): ApprovalPresentation {
  return { schemaVersion: 1, origin: "snapshot", toolCallId: "call", turnId: "turn", toolIdentity: kind === "generic" ? {} : { serviceKey: "mantianxing", sourceToolKey: kind === "booking" ? "room.reserve" : "meeting.cancel" }, configVersion: 1,
    operationName: kind === "booking" ? "会议室预约" : kind === "cancel" ? "取消会议预约" : "发送邮件",
    impactText: kind === "cancel" ? "即将取消以下会议，确认后将释放该会议室时段。" : "",
    fields: Object.entries(values).map(([label, displayValue]) => ({ key: label, label, displayValue, coveredArgumentPaths: [], sourceRefs: [] })),
    approvalBlocked: blocked, missingDetails: blocked ? ["尚未获取这场会议的完整详情，请先补齐信息再确认取消。"] : [],
    actions: [
      { id: "approve", label: kind === "booking" ? "确认预约" : kind === "cancel" ? "确认取消预约" : "确认执行", decision: "approve", reason: "" },
      { id: "modify", label: kind === "cancel" ? blocked ? "补齐会议详情" : "选择其他会议" : "修改信息", decision: "reject", reason: "固定修改指引" },
      { id: "abandon", label: kind === "cancel" ? "保留预约" : "放弃本次操作", decision: "reject", reason: "固定放弃指引" },
    ],
  };
}
