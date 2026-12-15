package com.beyondzy.demo.config.chat;
import com.beyondzy.demo.session.ChatSessions;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.model.*;
import io.agentscope.core.message.*;
import io.agentscope.core.util.JsonUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import reactor.core.publisher.Flux;
import static org.junit.jupiter.api.Assertions.*;
class HtmlUiTurnTest {
 @TempDir Path workspace;
 @Test void realHarnessSavesOnceAndCompressesNextRequest() throws Exception {
  var calls=new AtomicInteger(); String marker="ISOLATED_HTML_UNIQUE";
  Model model=new Model(){public String getModelName(){return "isolated-html-script";}
   public Flux<ChatResponse> stream(List<Msg> messages,List<ToolSchema> tools,GenerateOptions options){
    String title=ChatTestDatabase.titleInput(messages,tools);
    if(title!=null)return Flux.just(ChatResponse.builder().content(List.of(TextBlock.builder().text(title).build())).finishReason("stop").build());
    int index=calls.getAndIncrement();
    if(index==0){assertTrue(tools.stream().anyMatch(t->HtmlUiPolicy.TOOL_NAME.equals(t.getName())));
     return Flux.just(ChatResponse.builder().content(List.of(ToolUseBlock.builder().id("html-call")
       .name(HtmlUiPolicy.TOOL_NAME).input(Map.of("title","图示","summary","说明","html","<p>"+marker+"</p>"))
       .content(JsonUtils.getJsonCodec().toJson(Map.of("title","图示","summary","说明","html","<p>"+marker+"</p>"))).build())).finishReason("tool_calls").build());}
    assertFalse(JsonUtils.getJsonCodec().toJson(messages).contains(marker));
    var receipt=messages.stream().flatMap(m->m.getContentBlocks(ToolResultBlock.class).stream()).findFirst().orElseThrow();
    String text=com.beyondzy.demo.support.ContentValues.resultText(receipt);
    assertTrue(text.contains("saved"),text);
    var map=JsonUtils.getJsonCodec().fromJson(text,Map.class);
    return Flux.just(ChatResponse.builder().content(List.of(TextBlock.builder().text((String)map.get("reference")).build())).finishReason("stop").build());
   }};
  var policy=new HtmlUiPolicy(true,true,true,false,Set.of("1"),"test",(u,c)->true);
  try(var db=new ChatTestDatabase();var sessions=new ChatSessions(workspace,model,null,"1",db.display,db.readModels,db.agentSessions,
    List.of(),null,null,null,null,100,ChatTestDatabase.openUiPolicy(),policy)){
   sessions.submit("html-session","req","演示",null,null,"web-pc",null,HtmlUiPolicy.VERSION);
   long end=System.nanoTime()+java.time.Duration.ofSeconds(15).toNanos();
   while(!sessions.task("html-session","req").settled() && System.nanoTime()<end)Thread.sleep(25);
   assertEquals("completed",sessions.task("html-session","req").status());assertEquals(2,calls.get());
   try(var files=Files.walk(workspace.resolve("1/artifacts"))){assertEquals(1,files.filter(p->p.toString().endsWith(".json")).count());}
  }
 }
 @Test void budgetFailureSettlesRunAndStopsLogGrowth() throws Exception {
  var cancelled=new AtomicBoolean();var emitted=new AtomicInteger();
  Model model=new Model(){public String getModelName(){return "isolated-endless";}
   public Flux<ChatResponse> stream(List<Msg> m,List<ToolSchema> t,GenerateOptions o){
    return Flux.range(0,10000).map(n->{emitted.incrementAndGet();return ChatResponse.builder().content(List.of(
     ToolUseBlock.builder().id("overflow").name(HtmlUiPolicy.TOOL_NAME).content("x".repeat(4096)).build())).build();})
     .doOnCancel(()->cancelled.set(true));}};
  var policy=new HtmlUiPolicy(true,true,true,false,Set.of("1"),"test",(u,c)->true);
  try(var db=new ChatTestDatabase();var sessions=new ChatSessions(workspace,model,null,"1",db.display,db.readModels,db.agentSessions,
    List.of(),null,null,null,null,100,ChatTestDatabase.openUiPolicy(),policy)){
   sessions.submit("budget-session","req","演示",null,null,"web-pc",null,HtmlUiPolicy.VERSION);
   long end=System.nanoTime()+java.time.Duration.ofSeconds(15).toNanos();
   while(!sessions.task("budget-session","req").settled() && System.nanoTime()<end)Thread.sleep(25);
   assertTrue(sessions.task("budget-session","req").settled());
   assertNotEquals("completed",sessions.task("budget-session","req").status());assertTrue(cancelled.get());
   assertTrue(emitted.get()<100);assertFalse(Files.exists(workspace.resolve("1/artifacts")));
   System.out.println("HTML_BUDGET emitted="+emitted.get()+" status="+sessions.task("budget-session","req").status()+" upstreamCancelled="+cancelled.get());
  }
 }

}
