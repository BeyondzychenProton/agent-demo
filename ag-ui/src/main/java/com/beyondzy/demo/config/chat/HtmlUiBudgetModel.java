package com.beyondzy.demo.config.chat;

import io.agentscope.core.model.*;
import io.agentscope.core.message.Msg;
import io.agentscope.core.util.JsonUtils;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import reactor.core.publisher.Flux;

/** 在累积器接收前停止超额流；单个上游 chunk 的分配不属于硬内存隔离。 */
public final class HtmlUiBudgetModel implements Model {
    public static final long MAX_BYTES = 320L * 1024;
    private final Model delegate;
    private final AtomicLong received;
    public HtmlUiBudgetModel(Model delegate, AtomicLong received) { this.delegate=delegate; this.received=received; }
    @Override public String getModelName() { return delegate.getModelName(); }
    @Override public boolean supportsNativeStructuredOutput() { return delegate.supportsNativeStructuredOutput(); }
    @Override public boolean supportsNativeStructuredOutputWithTools() { return delegate.supportsNativeStructuredOutputWithTools(); }
    @Override public int getContextWindowSize() { return delegate.getContextWindowSize(); }
    @Override public Flux<ChatResponse> stream(List<Msg> messages,List<ToolSchema> tools,GenerateOptions options) {
        if (options != null && options.getMaxTokens() != null && options.getMaxCompletionTokens() != null)
            return Flux.error(new IllegalStateException("HTML生成预算选项冲突"));
        var budget = options != null && options.getMaxCompletionTokens() != null
                ? GenerateOptions.builder().maxCompletionTokens(Math.min(16384,options.getMaxCompletionTokens())).build()
                : GenerateOptions.builder().maxTokens(options != null && options.getMaxTokens()!=null ? Math.min(16384,options.getMaxTokens()) : 16384).build();
        return delegate.stream(messages,tools,GenerateOptions.mergeOptions(budget,options))
                .handle((chunk,sink)-> {
                    long bytes=JsonUtils.getJsonCodec().toJson(chunk.getContent()).getBytes(StandardCharsets.UTF_8).length;
                    if (received.addAndGet(bytes) >= MAX_BYTES) sink.error(new IllegalStateException("HTML生成超过轮次字节预算"));
                    else sink.next(chunk);
                });
    }
}
