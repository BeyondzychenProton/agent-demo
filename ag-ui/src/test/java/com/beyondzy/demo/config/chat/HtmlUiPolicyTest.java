package com.beyondzy.demo.config.chat;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
class HtmlUiPolicyTest {
 @Test void productionAlwaysDeniesAdmissionEvenWithAllSwitches() {
  var p=new HtmlUiPolicy(true,true,true,true,Set.of("1","*"),"r1");
  assertFalse(p.canGenerate("1")); assertFalse(p.canRender("2")); assertFalse(p.canRender("1","web-h5"));
  assertEquals(false,p.capabilities("1","web-pc").get("renderEnabled"));
 }
 @Test void explicitIsolatedAdmissionStillRequiresEveryBoundary() {
  var p=new HtmlUiPolicy(true,true,true,true,Set.of("1"),"r1",(u,c)->true);
  assertTrue(p.canGenerate("1")); assertFalse(p.canRender("2")); assertFalse(p.canRender("1","unknown"));
  assertFalse(p.canRender("1","web-h5")); assertTrue(p.metadata("1",null,"web-pc").isEmpty());
  assertTrue(p.metadata("1","unknown","web-pc").toString().contains("generationEnabled=false"));
 }
 @Test void tracingMutualExclusionIsProcessWide() {
  var p=new HtmlUiPolicy(true,false,false,false,Set.of(),"r1");
  assertThrows(IllegalStateException.class,()->p.validateTracing(true)); p.validateTracing(false);
  HtmlUiPolicy.disabled().validateTracing(true);
 }
}
