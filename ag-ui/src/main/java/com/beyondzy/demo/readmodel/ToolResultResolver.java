package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.contract.ThreadView;
import com.beyondzy.demo.contract.ToolResultSource;

/** 从已授权会话的原始投影读取结果，来源轮次和顺序取自真实回答，不由模型指定。 */
public final class ToolResultResolver {
    private ToolResultResolver() {}

    public static ToolResultSource resolve(ReadModelStore store, String thread, String answerId, String callId) {
        if (answerId == null || answerId.length() > 500 || callId == null || callId.isBlank() || callId.length() > 200)
            throw new IllegalArgumentException("结果引用不合法");
        var answer = store.raw(thread, answerId);
        if (answer == null || answer.turnId() == null || !answer.isCompletedAnswer()) throw new ReadModelStore.Gone("原始回答暂不可读");
        String sourceId = "tool:" + answer.turnId() + ":" + callId;
        var source = store.raw(thread, sourceId);
        Long answerOrder = store.order(thread, answerId), sourceOrder = store.order(thread, sourceId);
        if (source == null || !"tool".equals(source.kind()) || source.call() == null || source.result() == null
                || HtmlArtifactExposure.office(source.call().getName())
                || OpenUiCatalogExposure.internal(source.call().getName()) || !callId.equals(source.call().getId()) || !answer.turnId().equals(source.turnId())
                || answerOrder == null || sourceOrder == null || sourceOrder >= answerOrder)
            throw new ReadModelStore.Gone("原始工具结果暂不可读");
        var card = (ThreadView.ToolCardViewModel) ThreadViewAssembler.item(source);
        if (!"completed".equals(card.status()) && !"failed".equals(card.status()))
            throw new ReadModelStore.Gone("工具结果尚未完成");
        if (ReadModelStore.json(card.result()).length() > 512_000
                || ReadModelStore.json(card.result()).getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 2_097_152)
            throw new ReadModelStore.Gone("结果过大，请通过原工具记录分块读取");
        return new ToolResultSource(sourceId, callId, answer.turnId(), card.name(), card.status(), card.result());
    }
}
