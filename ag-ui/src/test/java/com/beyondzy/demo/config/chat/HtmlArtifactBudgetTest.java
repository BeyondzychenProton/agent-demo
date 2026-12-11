package com.beyondzy.demo.config.chat;
import org.junit.jupiter.api.Test;
import io.agentscope.core.model.*;
import io.agentscope.core.message.*;
import reactor.core.publisher.Flux;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
class HtmlArtifactBudgetTest {
 @Test void interleavedUnknownChunksStopUpstreamAndGrowth() {
  var emitted=new AtomicInteger(); var cancelled=new AtomicBoolean(); var received=new AtomicLong();
  Model source=new Model() {
   public String getModelName(){return "isolated-budget";}
   public Flux<ChatResponse> stream(List<Msg> m,List<ToolSchema> t,GenerateOptions o){
    assertEquals(16384,o.getMaxTokens()); assertNull(o.getMaxCompletionTokens());
    return Flux.range(0,10000).map(i->{emitted.incrementAndGet();return ChatResponse.builder().content(List.of(
      ToolUseBlock.builder().id("c"+(i%2)).content("中".repeat(1024)).build())).build();}).doOnCancel(()->cancelled.set(true));
   }
  };
  var bounded=new HtmlUiBudgetModel(source,received);
  assertThrows(IllegalStateException.class,()->bounded.stream(List.of(),List.of(),null).blockLast());
  assertTrue(cancelled.get()); assertTrue(emitted.get()<120); assertTrue(received.get()>=HtmlUiBudgetModel.MAX_BYTES);
  assertTrue(received.get()<HtmlUiBudgetModel.MAX_BYTES+8192);
  int stopped=emitted.get(); assertEquals(stopped,emitted.get());
 }
 @Test void singleLargeChunkFailsBeforeDownstream() {
  var seen=new AtomicInteger();
  Model source=new Model(){public String getModelName(){return "large";}
   public Flux<ChatResponse> stream(List<Msg>m,List<ToolSchema>t,GenerateOptions o){return Flux.just(ChatResponse.builder()
    .content(List.of(TextBlock.builder().text("x".repeat(400000)).build())).build());}};
  assertThrows(IllegalStateException.class,()->new HtmlUiBudgetModel(source,new AtomicLong()).stream(List.of(),List.of(),null)
    .doOnNext(c->seen.incrementAndGet()).blockLast()); assertEquals(0,seen.get());
 }
}
