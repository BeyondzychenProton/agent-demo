package com.beyondzy.demo.service.skill;

import static org.junit.jupiter.api.Assertions.*;

import com.baomidou.mybatisplus.core.*;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.beyondzy.demo.config.mybatis.*;
import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.mapper.directory.*;
import com.beyondzy.demo.mapper.skill.*;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.service.skill.impl.*;
import com.beyondzy.demo.service.skill.support.*;
import com.beyondzy.demo.service.skill.view.SkillPackageView;

import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

import javax.sql.DataSource;

/** 真正的 JDBC 事务覆盖原型流程，尤其验证失败不恢复、取消预览无副作用和历史保留。 */
class SkillPackageFlowTest {
    @Test
    void legacySkillWithoutOwnerCanBePreviewedAndRestored() {
        try (var test = new Fixture()) {
            var original =
                    test.packages.upload(
                            1,
                            "legacy-original",
                            "package.zip",
                            zip("legacy-skill", "'mantianxing:department.search'", null));
            test.commit(original, false, true);
            test.h.jdbc.update(
                    "UPDATE agentscope_skills SET create_by=NULL WHERE name='legacy-skill'");
            test.lifecycle.archive(1, "legacy-skill");
            var preview =
                    test.packages.upload(
                            1,
                            "legacy-restore",
                            "package.zip",
                            zip("legacy-skill", "'mantianxing:department.search'", null));
            assertEquals("PREVIEW", preview.state());
            assertEquals("未登记", preview.ownerName());
            assertTrue(preview.archive().archived());
            assertEquals(1, preview.tools().size());
            assertEquals("PUBLISHED", test.commit(preview, true, true).state());
        }
    }

    @Test
    void explicitReferencesAreDeduplicatedAndProviderQualified() {
        byte[] zip =
                zip(
                        "qualified-skill",
                        "'mantianxing:department.search' `mantianxing:department.search`"
                            + " 'other:department.search'",
                        "'mantianxing:user.search'");
        var inspection = SkillPackageInspector.inspect("package.zip", zip);
        assertFalse(inspection.structural());
        assertEquals(
                List.of(
                        "mantianxing:department.search",
                        "other:department.search",
                        "mantianxing:user.search"),
                inspection.dependencies().stream()
                        .map(SkillPackageInspector.SourceDependency::sourceKey)
                        .toList());
        assertTrue(inspection.skillMarkdown().contains("'mantianxing:department.search'"));
    }

    @Test
    void archivePreviewCancelRestoreAndPublishAreAtomicAndAudited() {
        try (var test = new Fixture()) {
            var preview =
                    test.packages.upload(
                            1,
                            "original",
                            "package.zip",
                            zip("office-skill", "'mantianxing:department.search'", null));
            assertEquals("PREVIEW", preview.state());
            assertNull(preview.versionId());
            assertEquals("数据库中的部门搜索说明", preview.tools().getFirst().description());
            assertEquals("mantianxing", preview.tools().getFirst().providerKey());
            assertEquals(0, test.count("agentscope_skills"));
            var published = test.commit(preview, false, true);
            assertEquals("PUBLISHED", published.state());
            assertEquals("0.0.1", published.currentPlatformVersion());
            assertEquals("1", published.status());
            test.packages.status(1, "office-skill", true);
            test.lifecycle.archive(1, "office-skill");
            assertEquals("1", test.admin.detail("office-skill").status());
            assertEquals(0, test.management.page(null, "all", "all", 1, 20).total());
            int history = test.count("ai_skill_operation");
            var restore =
                    test.packages.upload(
                            1,
                            "restore",
                            "new.zip",
                            zip("office-skill", "'mantianxing:department.search'", null));
            assertTrue(restore.archive().archived());
            // 关闭页面、查看原文、重新读取预览均不提交恢复。
            test.packages.source(1, Long.parseLong(restore.importId()), "SKILL.md");
            test.packages.preview(1, Long.parseLong(restore.importId()));
            assertEquals(history, test.count("ai_skill_operation"));
            assertThrows(SkillException.class, () -> test.commit(restore, false, false));
            assertTrue(test.lifecycle.state("office-skill").getArchivedFlag().equals("1"));
            assertThrows(SkillException.class, () -> test.admin.setEnabled("office-skill", true));
            // 用户确认后若工具变为不可用，发布失败必须回滚恢复、草稿和审计。
            test.h.jdbc.update("UPDATE ai_mcp_tool SET enabled=0 WHERE service_id=1");
            assertThrows(SkillException.class, () -> test.commit(restore, true, true));
            assertEquals("1", test.lifecycle.state("office-skill").getArchivedFlag());
            assertEquals(history, test.count("ai_skill_operation"));
            assertEquals(1, test.count("ai_skill_version"));
            test.h.jdbc.update("UPDATE ai_mcp_tool SET enabled=1 WHERE service_id=1");
            var draft = test.commit(restore, true, false);
            assertEquals("DRAFT", draft.state());
            assertEquals("0", test.lifecycle.state("office-skill").getArchivedFlag());
            assertEquals("1", test.admin.detail("office-skill").status());
            var next =
                    test.packages.publish(1, Long.parseLong(draft.versionId()), draft.revision());
            assertEquals("0.0.2", next.currentPlatformVersion());
            assertEquals(2, test.count("ai_skill_version"));
            int total = test.count("ai_skill_operation");
            test.packages.publish(1, Long.parseLong(next.versionId()), next.revision());
            assertEquals(total, test.count("ai_skill_operation"));
            assertEquals(
                    1,
                    test.h.jdbc.queryForObject(
                            "SELECT COUNT(*) FROM ai_skill_operation WHERE action='RESTORED'",
                            Integer.class));
        }
    }

    @Test
    void sameToolNameInAnotherMcpNeverSatisfiesMissingProviderAndStaleRestoreIsRejected() {
        try (var test = new Fixture()) {
            var missing =
                    test.packages.upload(
                            1,
                            "missing",
                            "package.zip",
                            zip("missing-skill", "'unknown:department.search'", null));
            assertFalse(missing.tools().getFirst().matched());
            assertThrows(SkillException.class, () -> test.commit(missing, false, true));
            assertEquals(0, test.count("ai_skill_version"));
            var draft = test.commit(missing, false, false);
            assertEquals("DRAFT", draft.state());
            var oldPreview =
                    test.packages.upload(
                            1,
                            "stale",
                            "package.zip",
                            zip("missing-skill", "'mantianxing:department.search'", null));
            test.lifecycle.archive(1, "missing-skill");
            assertThrows(SkillException.class, () -> test.commit(oldPreview, false, false));
            assertEquals("1", test.lifecycle.state("missing-skill").getArchivedFlag());
        }
    }

    private static byte[] zip(String name, String body, String reference) {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(bytes)) {
                zip.putNextEntry(new ZipEntry("SKILL.md"));
                zip.write(
                        ("---\nname: " + name + "\nversion: 1.0.0\ndescription: 包描述\n---\n" + body)
                                .getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                if (reference != null) {
                    zip.putNextEntry(new ZipEntry("references/tools.md"));
                    zip.write(reference.getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
            }
            return bytes.toByteArray();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static class Fixture implements AutoCloseable {
        final SkillAdminHarness h = SkillAdminHarness.open();
        final SkillPackageService packages;
        final SkillLifecycleService lifecycle;
        final SkillManagementService management;
        final SkillAdminServiceImpl admin;
        final SqlSessionTemplate session;

        Fixture() {
            h.user(1, null, 0, true);
            h.jdbc.update("UPDATE app_user SET name='操作管理员' WHERE id=1");
            h.jdbc.update(
                    "INSERT INTO ai_mcp_service"
                        + " VALUES(1,'mantianxing','满天星',1),(2,'other','其他服务',1)");
            h.jdbc.update(
                    "INSERT INTO ai_mcp_tool"
                        + " VALUES(1,1,'department.search','数据库中的部门搜索说明',0,1,1),(2,2,'department.search','其他服务的同名工具',1,1,1)");
            DataSource dataSource = h.jdbc.getDataSource();
            var configuration =
                    new MybatisConfiguration(
                            new Environment(
                                    "package-test",
                                    new SpringManagedTransactionFactory(),
                                    dataSource));
            var global = new GlobalConfig();
            global.setBanner(false);
            global.setDbConfig(new GlobalConfig.DbConfig());
            global.setMetaObjectHandler(new MybatisPlusMetaObjectHandler());
            GlobalConfigUtils.setGlobalConfig(configuration, global);
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.addInterceptor(MybatisPages.interceptor());
            for (Class<?> mapper :
                    List.of(
                            SkillMapper.class,
                            SkillResourceMapper.class,
                            SkillVersionMapper.class,
                            SkillVersionFileMapper.class,
                            SkillVersionDependencyMapper.class,
                            SkillImportMapper.class,
                            SkillReleaseMapper.class,
                            SkillManagementMapper.class,
                            SkillLifecycleMapper.class,
                            SkillOperationMapper.class,
                            SkillToolMapper.class,
                            AgentSkillMapper.class,
                            com.beyondzy.demo.mapper.skill.AgentSkillConfigMapper.class,
                            UserMapper.class,
                            DirectoryDepartmentMapper.class,
                            DirectoryUserMapper.class)) configuration.addMapper(mapper);
            SqlSessionFactory factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
            session = new SqlSessionTemplate(factory);
            var tx = new DataSourceTransactionManager(dataSource);
            var visibility =
                    new SkillVisibilityServiceImpl(
                            mapper(UserMapper.class),
                            mapper(DirectoryUserMapper.class),
                            mapper(DirectoryDepartmentMapper.class),
                            mapper(AgentSkillMapper.class),
                            SkillAdminHarness.legacyPermissions());
            var baselines =
                    new SkillBaselineMigrator(
                            mapper(SkillMapper.class),
                            mapper(SkillResourceMapper.class),
                            mapper(SkillVersionMapper.class),
                            mapper(SkillVersionFileMapper.class),
                            mapper(SkillReleaseMapper.class),
                            mapper(AgentSkillMapper.class));
            var life =
                    new SkillLifecycleServiceImpl(
                            mapper(SkillLifecycleMapper.class),
                            mapper(SkillOperationMapper.class),
                            mapper(SkillMapper.class),
                            mapper(SkillVersionMapper.class),
                            mapper(SkillReleaseMapper.class),
                            mapper(UserMapper.class));
            lifecycle = proxy(life, tx);
            admin =
                    new SkillAdminServiceImpl(
                            mapper(SkillMapper.class),
                            mapper(SkillResourceMapper.class),
                            mapper(AgentSkillMapper.class),
                            mapper(com.beyondzy.demo.mapper.skill.AgentSkillConfigMapper.class),
                            mapper(SkillVersionMapper.class),
                            visibility,
                            baselines,
                            mapper(SkillReleaseMapper.class));
            admin.setLifecycle(lifecycle);
            var catalog =
                    new SkillResourceCatalogImpl(
                            new StaticListableBeanFactory()
                                    .getBeanProvider(com.beyondzy.demo.mcp.McpServer.class),
                            mapper(SkillToolMapper.class));
            var imports =
                    new SkillImportServiceImpl(
                            mapper(SkillImportMapper.class),
                            mapper(SkillMapper.class),
                            mapper(SkillVersionMapper.class),
                            mapper(SkillVersionFileMapper.class),
                            mapper(SkillVersionDependencyMapper.class),
                            visibility,
                            catalog,
                            tx);
            imports.setLifecycle(lifecycle);
            var versions =
                    new SkillVersionServiceImpl(
                            mapper(SkillVersionMapper.class),
                            mapper(SkillVersionFileMapper.class),
                            mapper(SkillVersionDependencyMapper.class),
                            mapper(SkillMapper.class),
                            mapper(SkillResourceMapper.class),
                            visibility,
                            catalog,
                            mapper(SkillReleaseMapper.class),
                            baselines,
                            tx);
            versions.setLifecycle(lifecycle);
            management =
                    new SkillManagementServiceImpl(
                            mapper(SkillManagementMapper.class),
                            mapper(SkillMapper.class),
                            baselines,
                            versions,
                            admin,
                            mapper(SkillVersionMapper.class));
            packages =
                    proxy(
                            new SkillPackageServiceImpl(
                                    imports,
                                    versions,
                                    management,
                                    lifecycle,
                                    mapper(SkillToolMapper.class),
                                    mapper(SkillVersionMapper.class),
                                    mapper(SkillMapper.class),
                                    mapper(SkillReleaseMapper.class),
                                    admin,
                                    mapper(UserMapper.class),
                                    mapper(SkillVersionDependencyMapper.class)),
                            tx);
        }

        <T> T mapper(Class<T> type) {
            return session.getMapper(type);
        }

        SkillPackageView commit(SkillPackageView view, boolean restore, boolean publish) {
            return packages.commit(
                    1,
                    Long.parseLong(view.importId()),
                    view.revision(),
                    restore,
                    view.archive().revision(),
                    publish);
        }

        int count(String table) {
            return h.jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        }

        @SuppressWarnings("unchecked")
        private static <T> T proxy(T target, DataSourceTransactionManager tx) {
            var factory = new ProxyFactory(target);
            factory.addAdvice(
                    new TransactionInterceptor(tx, new AnnotationTransactionAttributeSource()));
            return (T) factory.getProxy();
        }

        @Override
        public void close() {
            h.close();
        }
    }
}
