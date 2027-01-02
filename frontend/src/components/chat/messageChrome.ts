export function messageChrome(input: {
  role: "user" | "assistant" | "reasoning";
  partial?: boolean;
  localPhase?: string | null;
}): { eyebrow: string; showCaret: boolean } {
  if (input.role === "user") {
    // 提交阶段只用于发送锁，不在用户消息下面再写一行状态。
    return { eyebrow: input.localPhase === "processing" ? "用户 · 处理中" : "用户", showCaret: false };
  }
  if (input.role === "reasoning") {
    // DeepSeek title is always「思考」; running is conveyed by shimmer + preview, not the title.
    return {
      eyebrow: "思考",
      showCaret: !!input.partial,
    };
  }
  return {
    eyebrow: "助手",
    showCaret: !!input.partial,
  };
}
