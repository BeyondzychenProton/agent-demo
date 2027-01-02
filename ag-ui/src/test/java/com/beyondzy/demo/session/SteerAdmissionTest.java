package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;

import com.beyondzy.demo.readmodel.ChatHistory;
import com.beyondzy.demo.readmodel.ChatItems;
import com.beyondzy.demo.readmodel.CommandProjection;
import com.beyondzy.demo.readmodel.ReadModelStore;
import io.agentscope.core.message.*;
import io.agentscope.core.session.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 使用 SDK 实际提交的存储快照，恢复分支互相独立。 */
class SteerAdmissionTest {
    @Test void closeCheckpointAndRestart(@TempDir Path root) throws Exception {
        P0BoundaryProbe.root = root;
        Map<String,P0BoundaryProbe.Disk> cuts;
        try (var p = new P0BoundaryProbe("hold")) {
            var a = p.s.submit("A","first");
            assertTrue(p.entered.await(15,TimeUnit.SECONDS));
            var run = p.inbox().runId();
            var valid = new SteerAdmission.Window(a.turnId(),run,List.of());
            var stale = new SteerAdmission.Window("old",run,List.of());
            assertNull(stale.steer(p.log,"wrong","same","h",10));
            var call = Msg.builder().role(MsgRole.ASSISTANT).content(P0BoundaryProbe.call("write","x")).build();
            var unpaired = new SteerAdmission.Window(a.turnId(),run,List.of(call));
            assertNull(unpaired.steer(p.log,"early","same","h",10));
            for (var id:List.of("B","D","B")) assertEquals(id,valid.steer(p.log,id,"same","h",10).id());
            assertEquals(3,p.inbox().commands().size());
            p.release.countDown();
            p.idle();
            assertNull(valid.steer(p.log,"late","same","h",10));
            cuts = p.cuts;
            assertEquals(List.of("input-A-0","input-B-0","input-D-0"),p.seen.getLast());
        }
        for (var cut:List.of("command","state/checkpoint","inbox/applied")) {
            try (var r = new P0BoundaryProbe("restore",Objects.requireNonNull(cuts.get(cut)),1)) {
                var log = r.log;
                var turns = SessionTurns.read(log);
                assertEquals("inbox/applied".equals(cut),turns.applied().contains("B"));
                var items = new ChatItems();
                var commands = new CommandProjection();
                log.inbox().scan(0,log.inbox().head().seq()).forEach(commands::inbox);
                long through = log.head().seq();
                for (var fact:log.scan(0,through)) {
                    items.apply(fact);
                    commands.execution(fact);
                }
                assertEquals("inbox/applied".equals(cut)?"applied":"processing",
                        commands.checkpoint().commands().get(1).status());
                var initial = items.drainChanges();
                assertEquals("command".equals(cut)?1:3,initial.stream().filter(i->"user".equals(i.role())).count());
                var resumed = new ChatItems();
                resumed.restore(ReadModelStore.decode(ReadModelStore.json(items.checkpoint()),ChatItems.Checkpoint.class));
                var restoredCommands = new CommandProjection();
                restoredCommands.restore(commands.checkpoint());
                var lease = log.acquire("recovery",Duration.ofSeconds(1));
                log.release(lease);
                r.s.start();
                r.s.resume(turns.latest().turnId());
                P0BoundaryProbe.waitFor(()->!r.seen.isEmpty());
                r.idle();
                for (var fact:log.scan(through,log.head().seq())) {
                    resumed.apply(fact);
                    restoredCommands.execution(fact);
                }
                assertEquals("applied",restoredCommands.checkpoint().commands().get(1).status());
                assertEquals("command".equals(cut)?2:0,resumed.drainChanges().stream().filter(i->"user".equals(i.role())).count());
                assertEquals(List.of(List.of("input-A-0","input-B-0","input-D-0")),r.seen);
                assertEquals(3,ChatHistory.snapshot("p0",log).items().stream().filter(i->"user".equals(i.role())).count());
            }
        }
    }
}
