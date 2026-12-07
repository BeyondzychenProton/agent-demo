package com.beyondzy.demo.service.skill;

import com.beyondzy.demo.service.skill.support.SkillDraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.exception.skill.SkillException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** session-chat 的绑定是覆盖写。停用和不可见的技能不能新绑上，已经绑上的停用行还在。 */
class AgentSkillBindingTest {
    @Test
    void revisionMigrationIsRepeatableAndPreservesSavedRevision() throws Exception {
        var ds=new org.h2.jdbcx.JdbcDataSource();
        ds.setURL("jdbc:h2:mem:binding_migration_"+java.util.UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(ds);
        String ddl=new org.springframework.core.io.ClassPathResource("db/mysql/V24__agent_skill_revision.sql")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                .replace("ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci","");
        for (String statement:ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        assertEquals(0L,jdbc.queryForObject("SELECT revision FROM ai_agent_skill_config",Long.class));
        jdbc.update("UPDATE ai_agent_skill_config SET revision=9");
        for (String statement:ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        assertEquals(9L,jdbc.queryForObject("SELECT revision FROM ai_agent_skill_config",Long.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_skill_config",Integer.class));
    }

    @Test
    void stalePagesCannotOverwriteBindingsEvenAfterTheyBecomeEmpty() {
        try (var h=people()) {
            create(h,"first","0",null);create(h,"second","0",null);
            long revision=h.admin.agent("session-chat").revision();
            h.admin.replaceBindings(1,"session-chat",List.of("first"),revision);
            assertEquals(409,assertThrows(SkillException.class,
                    ()->h.admin.replaceBindings(1,"session-chat",List.of("second"),revision)).status());
            assertEquals("first",h.admin.agent("session-chat").skills().getFirst().name());
            h.admin.replaceBindings(1,"session-chat",List.of(),revision+1);
            assertEquals(409,assertThrows(SkillException.class,
                    ()->h.admin.replaceBindings(1,"session-chat",List.of("second"),revision+1)).status());
            assertEquals(0,h.bindings());assertEquals(revision+2,h.admin.agent("session-chat").revision());
        }
    }

    @Test
    void validationOrInsertFailureRollsBackRevisionAndOriginalBindings() {
        try (var h=people()) {
            create(h,"first","0",null);
            h.admin.replaceBindings(1,"session-chat",List.of("first"),0);
            assertThrows(SkillException.class,()->h.admin.replaceBindings(1,"session-chat",List.of("missing"),1));
            assertEquals(1,h.admin.agent("session-chat").revision());assertEquals(1,h.bindings());
            h.jdbc.execute("ALTER TABLE ai_agent_skill ADD CONSTRAINT no_new_binding CHECK (created_by <> 2)");
            assertThrows(RuntimeException.class,()->h.admin.replaceBindings(2,"session-chat",List.of("first"),1));
            assertEquals(1,h.admin.agent("session-chat").revision());assertEquals(1,h.bindings());
            assertEquals(1L,h.jdbc.queryForObject("SELECT created_by FROM ai_agent_skill",Long.class));
        }
    }

    @Test
    void concurrentSavesUsingSameRevisionOnlyAcceptOne() throws Exception {
        try (var h=people();var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            create(h,"first","0",null);create(h,"second","0",null);
            var gate=new java.util.concurrent.CountDownLatch(1);
            var saves=new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
            for (String name:List.of("first","second")) saves.add(pool.submit(()->{
                gate.await();
                try { h.admin.replaceBindings(1,"session-chat",List.of(name),0);return 200; }
                catch (SkillException error) { return error.status(); }
            }));
            gate.countDown();
            var results=new java.util.ArrayList<Integer>();
            for (var save:saves) results.add(save.get(10,java.util.concurrent.TimeUnit.SECONDS));
            java.util.Collections.sort(results);assertEquals(List.of(200,409),results);
            assertEquals(1,h.bindings());assertEquals(1,h.admin.agent("session-chat").revision());
        }
    }


    @Test
    void replaceDedupesAndEmptyListClears() {
        try (SkillAdminHarness harness = people()) {
            create(harness, "meeting-booking", "0", null);
            create(harness, "directory-search", "0", null);
            harness.admin.replaceBindings(1, SkillJdbc.SESSION_AGENT,
                    List.of("meeting-booking", "meeting-booking", "directory-search"), harness.admin.agent("session-chat").revision());
            harness.admin.replaceBindings(1, SkillJdbc.SESSION_AGENT,
                    List.of("directory-search", "meeting-booking"), harness.admin.agent("session-chat").revision());
            assertEquals(2, harness.bindings());
            assertNotNull(harness.jdbc.queryForObject(
                    "SELECT gmt_create FROM ai_agent_skill WHERE skill_id = (SELECT id FROM agentscope_skills WHERE name = 'meeting-booking')",
                    java.sql.Timestamp.class));

            harness.admin.replaceBindings(1, SkillJdbc.SESSION_AGENT, List.of(), harness.admin.agent("session-chat").revision());
            assertEquals(0, harness.bindings());
            assertEquals(409, assertThrows(SkillException.class, () -> harness.admin.delete("meeting-booking")).status());
            assertEquals(1, harness.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM agentscope_skills WHERE name = 'meeting-booking'", Integer.class));
            assertEquals(404, assertThrows(SkillException.class,
                    () -> harness.admin.replaceBindings(1, "office-assistant", List.of(), harness.admin.agent("session-chat").revision())).status());
        }
    }

    @Test
    void rejectsDisabledAndInvisibleWhileExistingDisabledBindingStays() {
        try (SkillAdminHarness harness = people()) {
            create(harness, "public-skill", "0", null);
            create(harness, "owner-skill", "2", null);
            harness.admin.replaceBindings(1, SkillJdbc.SESSION_AGENT, List.of("public-skill", "owner-skill"), harness.admin.agent("session-chat").revision());
            harness.admin.setEnabled("public-skill", false);

            harness.admin.replaceBindings(1, SkillJdbc.SESSION_AGENT, List.of("public-skill", "owner-skill"), harness.admin.agent("session-chat").revision());
            assertEquals(2, harness.bindings());

            create(harness, "unbound-owner", "2", null);
            SkillException hidden = assertThrows(SkillException.class, () -> harness.admin.replaceBindings(
                    2, SkillJdbc.SESSION_AGENT, List.of("unbound-owner"), harness.admin.agent("session-chat").revision()));
            assertEquals(400, hidden.status());
            assertEquals(2, harness.bindings());

            create(harness, "unbound-disabled", "0", null);
            harness.admin.setEnabled("unbound-disabled", false);
            assertEquals(400, assertThrows(SkillException.class, () -> harness.admin.replaceBindings(
                    1, SkillJdbc.SESSION_AGENT, List.of("public-skill", "owner-skill", "unbound-disabled"), harness.admin.agent("session-chat").revision())).status());
            assertEquals(2, harness.bindings());

            assertEquals(409, assertThrows(SkillException.class, () -> harness.admin.delete("public-skill")).status());
            assertEquals(1, harness.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai_agent_skill b JOIN agentscope_skills s ON s.id = b.skill_id WHERE s.name = 'public-skill'",
                    Integer.class));
        }
    }

    private static SkillAdminHarness people() {
        SkillAdminHarness harness = SkillAdminHarness.open();
        harness.department(10, null, "甲");
        harness.department(20, null, "乙");
        harness.user(1, 101L, 10, true);
        harness.user(2, 102L, 20, false);
        return harness;
    }

    private static void create(SkillAdminHarness harness, String name, String scope, Long departmentId) {
        harness.admin.create(1, new SkillDraft(name, "说明", "正文", scope, departmentId, "0", List.of()));
    }
}
