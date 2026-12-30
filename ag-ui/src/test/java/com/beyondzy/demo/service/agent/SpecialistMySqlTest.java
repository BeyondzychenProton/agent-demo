package com.beyondzy.demo.service.agent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.mapper.agent.SpecialistMapper;
import com.beyondzy.demo.mapper.agent.SpecialistMapper.Work;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper;
import com.beyondzy.demo.service.user.UserService;
import java.nio.file.*;
import java.time.Duration;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.session.*;
import java.util.*;
import java.util.concurrent.*;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

/** 仅允许显式指定的空白隔离库。从 V2 开始执行，禁止重置任何现有库。 */
@EnabledIfEnvironmentVariable(named="SPECIALIST_TEST_MYSQL_URL", matches=".+")
class SpecialistMySqlTest {
    @org.junit.jupiter.api.io.TempDir Path workspace;
    @Test void migrationAndReleaseRace() throws Exception {
        try (var ds = testDatabase()) {
            verifyStorage(ds);
        }
    }

    private static com.zaxxer.hikari.HikariDataSource testDatabase() {
        var ds = new com.zaxxer.hikari.HikariDataSource();
        ds.setJdbcUrl(System.getenv("SPECIALIST_TEST_MYSQL_URL"));
        ds.setUsername(System.getenv("SPECIALIST_TEST_MYSQL_USER"));
        ds.setPassword(System.getenv("SPECIALIST_TEST_MYSQL_PASSWORD"));
        return ds;
    }

    private static SpecialistMapper registry(javax.sql.DataSource ds) {
        var config = new Configuration(new Environment("specialist", new SpringManagedTransactionFactory(), ds));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(SpecialistMapper.class);
        return new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config)).getMapper(SpecialistMapper.class);
    }

    private void verifyStorage(javax.sql.DataSource ds) throws Exception {
        var jdbc = new JdbcTemplate(ds);
        assertTrue(jdbc.queryForObject("SELECT DATABASE()",String.class).matches("specialist_test_[a-zA-Z0-9_]+"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()",Integer.class));
        var scripts = scripts();
        for (var path : scripts.headMap(31).values()) migrate(ds,path);
        verifyStorageAfterV30(ds,jdbc,scripts);
    }

    static TreeMap<Integer,Path> scripts() throws Exception {
        var scripts = new TreeMap<Integer,Path>();
        try (var files = Files.list(Path.of("src/main/resources/db/mysql"))) {
            files.filter(f -> f.getFileName().toString().matches("V[0-9]+__.*[.]sql")).forEach(f ->
                    scripts.put(Integer.parseInt(f.getFileName().toString().split("__")[0].substring(1)),f));
        }
        return scripts;
    }

    static void migrate(javax.sql.DataSource ds, Path path) {
        var runner = new ResourceDatabasePopulator(new FileSystemResource(path));
        runner.setSqlScriptEncoding("UTF-8");
        runner.execute(ds);
    }

    private void verifyStorageAfterV30(javax.sql.DataSource ds,JdbcTemplate jdbc,TreeMap<Integer,Path> scripts) throws Exception {
        var mapper = registry(ds);
        var users = mock(UserService.class);
        var admin = new UserBean();
        admin.setId(1L);
        admin.setIsAdmin(UserBean.ADMINISTRATOR);
        when(users.findById(1)).thenReturn(admin);
        var catalog = new SpecialistCatalog(mapper,mock(KnowledgeAccessMapper.class),users);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var role = SpecialistRuntimeTest.role("会议岗",true);
        assertTrue(mapper.current().isEmpty());
        tx.executeWithoutResult(t -> catalog.publish(1,"meeting",0,role));
        assertEquals(role,catalog.definitions(1).getFirst().definition());
        assertEquals(0,jdbc.queryForObject("SELECT revision FROM ai_agent_skill_config WHERE agent_id='meeting'",Integer.class));
        var gate = new CyclicBarrier(2);
        Callable<Integer> publish = () -> {
            gate.await(5,TimeUnit.SECONDS);
            try {
                tx.executeWithoutResult(t -> catalog.publish(1,"meeting",1,role));
                return 200;
            } catch (SkillException error) { return error.status(); }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(publish);
            var right = pool.submit(publish);
            assertEquals(Set.of(200,409),Set.of(left.get(),right.get()));
        }
        assertEquals(2,mapper.latest("meeting").revision());
        assertEquals(1,mapper.current().size());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM ai_specialist_release",Integer.class));
        var work = new Work(UUID.randomUUID().toString(),11,"Root","meeting");
        mapper.register(work);
        mapper.register(new Work(UUID.randomUUID().toString(),11,"Root","meeting"));
        assertEquals(work,mapper.find(11,"Root","meeting"));
        assertNull(mapper.find(11,"root","meeting"));
        assertEquals(work,mapper.work(work.workId()));
        assertEquals(List.of(work),mapper.byRoot(11,"Root"));
        assertTrue(mapper.byRoot(11,"root").isEmpty());
        assertTrue(mapper.byRoot(12,"Root").isEmpty());
        assertEquals(List.of(work),mapper.page(""));
        assertTrue(mapper.page(work.workId()).isEmpty());
        assertThrows(IllegalStateException.class, () -> new SpecialistJournal(mapper, ds, "mysql"));
        migrate(ds,scripts.get(31));
        assertEquals("local", mapper.storage(work.workId()));
        var store = new SpecialistJournal(mapper, ds, "mysql");
        assertThrows(IllegalStateException.class, () -> store.requireStore(work.workId()));
        var next = new Work(UUID.randomUUID().toString(),11,"other","meeting");
        store.register(next);
        assertThrows(IllegalStateException.class, () -> new SpecialistJournal(mapper,ds,"local").requireStore(next.workId()));
        var ctx = RuntimeContext.builder().userId("11").sessionId(next.workId()).build();
        assertThrows(SkillException.class, () -> store.open(new SessionKey("12","meeting",next.workId()),ctx));
        var key = new SessionKey("11","meeting",next.workId());
        var a = store.open(key,ctx);
        var b = new SpecialistJournal(mapper,ds,"mysql").open(key,ctx);
        var old = a.acquire("first",Duration.ofSeconds(30));
        assertThrows(SessionLogException.class, () -> b.acquire("other",Duration.ofSeconds(30)));
        b.sealWriter("first");
        var replacement = b.acquire("second",Duration.ofSeconds(30));
        assertThrows(SessionLogException.class, () -> a.renew(old,Duration.ofSeconds(30)));
        b.release(replacement);
        sharedApproval(mapper,ds);
        MeetingPilot.run(ds,workspace.resolve("meeting-pilot"));
    }

    /** 子进程只能处理父测试刚登记的随机工作。双方不交换日志或待办对象。 */
    public static void main(String[] args) throws Exception {
        try (var ds = testDatabase()) {
            var jdbc = new JdbcTemplate(ds);
            assertTrue(jdbc.queryForObject("SELECT DATABASE()",String.class).matches("specialist_test_[a-zA-Z0-9_]+"));
            var mapper = registry(ds);
            assertEquals(new Work(args[1],11,"root","meeting"),mapper.find(11,"root","meeting"));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM ai_specialist_journal WHERE work_id=?",Integer.class,args[1]));
            var f = new SpecialistRuntimeTest();
            f.workspace = Path.of(args[0]);
            f.setup();
            try (var first = f.open(mapper,f.workspace,ds,"mysql")) {
                assertEquals(args[1],f.run(first,f.meeting,"booking","订会","suspended").workId());
                assertEquals(0,f.writes.get());
            }
        }
    }

    private void sharedApproval(SpecialistMapper mapper, javax.sql.DataSource ds) throws Exception {
        var workId = UUID.randomUUID().toString();
        mapper.registerShared(new Work(workId,11,"root","meeting"));
        var java = Path.of(System.getProperty("java.home"),"bin","java");
        var builder = new ProcessBuilder(java.toString(),SpecialistMySqlTest.class.getName(),
                workspace.resolve("first").toString(),workId);
        builder.environment().put("CLASSPATH",System.getProperty("java.class.path"));
        var child = builder.redirectErrorStream(true).redirectOutput(workspace.resolve("worker.log").toFile()).start();
        try {
            assertTrue(child.waitFor(45,TimeUnit.SECONDS));
            assertEquals(0,child.exitValue(),"测试子进程未留下待审批任务");
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor(10,TimeUnit.SECONDS);
        }
        var f = new SpecialistRuntimeTest();
        f.workspace = workspace;
        f.setup();
        var key = f.meeting;
        try (var second = f.open(mapper,workspace.resolve("second"),ds,"mysql");
             var third = f.open(mapper,workspace.resolve("third"),ds,"mysql");
             var pool = Executors.newFixedThreadPool(2)) {
            second.recover();
            assertTrue(second.interactions(key).containsKey("book-1"));
            var receipt = new SpecialistRuntime.Receipt(workId,second.owned(key,workId).task("job-booking"));
            var pending = new SpecialistRuntime.Pending(workId,receipt.command().turnId(),"book-1");
            assertEquals(0,f.writes.get());
            var gate = new CyclicBarrier(2);
            var left = pool.submit(() -> {gate.await(5,TimeUnit.SECONDS);return second.answer(key,pending,"approve",null);});
            var right = pool.submit(() -> {gate.await(5,TimeUnit.SECONDS);return third.answer(key,pending,"approve",null);});
            var one = left.get(20,TimeUnit.SECONDS);
            var two = right.get(20,TimeUnit.SECONDS);
            assertNotEquals(one.created(),two.created());
            assertEquals(one.commandId(),two.commandId());
            var result = second.awaitAnswer(key,pending,one).block(Duration.ofSeconds(30));
            assertEquals("completed",result.status(),result.error());
            assertEquals(1,f.writes.get());
            assertEquals("已核对",third.output(key,receipt).text());
            assertEquals(receipt.command().turnId(),third.submit(key,"booking","订会").command().turnId());
        }
    }
}
