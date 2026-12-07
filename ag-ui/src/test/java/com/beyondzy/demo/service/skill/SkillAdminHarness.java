package com.beyondzy.demo.service.skill;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.beyondzy.demo.config.SkillTestSchema;
import com.beyondzy.demo.config.mybatis.MybatisPages;
import com.beyondzy.demo.config.mybatis.MybatisPlusMetaObjectHandler;
import com.beyondzy.demo.config.skill.SkillGovernanceSchemaRunner;
import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.mapper.directory.DirectoryDepartmentMapper;
import com.beyondzy.demo.mapper.directory.DirectoryUserMapper;
import com.beyondzy.demo.config.SkillImportSchema;
import com.beyondzy.demo.mapper.skill.AgentSkillMapper;
import com.beyondzy.demo.mapper.skill.AgentSkillConfigMapper;
import com.beyondzy.demo.mapper.skill.SkillReleaseMapper;
import com.beyondzy.demo.mapper.skill.SkillManagementMapper;
import com.beyondzy.demo.mapper.skill.SkillMapper;
import com.beyondzy.demo.mapper.skill.SkillResourceMapper;
import com.beyondzy.demo.mapper.skill.SkillImportMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionDependencyMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionFileMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionMapper;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.service.skill.SkillImportService;
import com.beyondzy.demo.service.skill.SkillVersionService;
import com.beyondzy.demo.service.skill.impl.SkillAdminServiceImpl;
import com.beyondzy.demo.service.skill.impl.SkillBaselineMigrator;
import com.beyondzy.demo.service.skill.impl.SkillImportServiceImpl;
import com.beyondzy.demo.service.skill.impl.SkillResourceCatalogImpl;
import com.beyondzy.demo.service.skill.impl.SkillVersionServiceImpl;
import com.beyondzy.demo.service.skill.impl.SkillVisibilityServiceImpl;
import io.agentscope.extensions.jdbc.skill.JdbcAgentSkillRepository;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.LocalCacheScope;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** 管理端技能测试的 H2：V6、治理列、通讯录和带审计填充的 Mapper。 */
final class SkillAdminHarness implements AutoCloseable {
    final JdbcTemplate jdbc;
    final SkillAdminService admin;
    final SkillImportService imports;
    final SkillVersionService versions;
    final SkillBaselineMigrator baselines;
    final SkillVisibilityService visibility;
    final JdbcAgentSkillRepository repository;
    private final SqlSession session;

    private SkillAdminHarness(
            JdbcTemplate jdbc,
            SkillAdminService admin,
            SkillImportService imports,
            SkillVersionService versions,
            SkillBaselineMigrator baselines,
            SkillVisibilityService visibility,
            JdbcAgentSkillRepository repository,
            SqlSession session) {
        this.jdbc = jdbc;
        this.admin = admin;
        this.imports = imports;
        this.versions = versions;
        this.baselines = baselines;
        this.visibility = visibility;
        this.repository = repository;
        this.session = session;
    }

    static com.beyondzy.demo.service.permission.PermissionPolicyService legacyPermissions() {
        var policy = org.mockito.Mockito.mock(com.beyondzy.demo.service.permission.PermissionPolicyService.class);
        org.mockito.Mockito.when(policy.granted(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(true);
        // 这些用例只测试内容可见性；实际授权交集由 MySQL 集成测试覆盖。
        var view = org.mockito.Mockito.mock(com.beyondzy.demo.service.permission.PermissionPolicyService.View.class);
        org.mockito.Mockito.when(view.granted(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any())).thenReturn(true);
        org.mockito.Mockito.when(policy.readView(org.mockito.ArgumentMatchers.anyLong())).thenReturn(view);
        return policy;
    }

    static SkillAdminHarness open() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:admin-" + System.nanoTime()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        dataSource.setUser("sa");
        SkillTestSchema.create(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        directory(jdbc);
        new SkillGovernanceSchemaRunner(dataSource).ensure();
        SkillImportSchema.create(dataSource);
        SqlSession session = session(dataSource);
        SkillVisibilityService visibility = new SkillVisibilityServiceImpl(
                session.getMapper(UserMapper.class),
                session.getMapper(DirectoryUserMapper.class),
                session.getMapper(DirectoryDepartmentMapper.class),
                session.getMapper(AgentSkillMapper.class), legacyPermissions());
        SkillBaselineMigrator baselines = new SkillBaselineMigrator(
                session.getMapper(SkillMapper.class),
                session.getMapper(SkillResourceMapper.class),
                session.getMapper(SkillVersionMapper.class),
                session.getMapper(SkillVersionFileMapper.class),
                session.getMapper(SkillReleaseMapper.class), session.getMapper(AgentSkillMapper.class));
        SkillAdminServiceImpl rawAdmin = new SkillAdminServiceImpl(
                session.getMapper(SkillMapper.class),
                session.getMapper(SkillResourceMapper.class),
                session.getMapper(AgentSkillMapper.class),
                session.getMapper(AgentSkillConfigMapper.class),
                session.getMapper(SkillVersionMapper.class),
                visibility, baselines, session.getMapper(SkillReleaseMapper.class));
        var advice = new org.springframework.transaction.interceptor.TransactionInterceptor();
        advice.setTransactionManager(new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
        advice.setTransactionAttributeSource(new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource());
        advice.afterPropertiesSet();
        var proxy = new org.springframework.aop.framework.ProxyFactory(rawAdmin);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(advice);
        SkillAdminService admin = (SkillAdminService) proxy.getProxy();
        SkillResourceCatalogImpl catalog = new SkillResourceCatalogImpl(java.util.List.of());
        SkillImportService imports = new SkillImportServiceImpl(
                session.getMapper(SkillImportMapper.class),
                session.getMapper(SkillMapper.class),
                session.getMapper(SkillVersionMapper.class),
                session.getMapper(SkillVersionFileMapper.class),
                session.getMapper(SkillVersionDependencyMapper.class),
                visibility,
                catalog,
                null);
        SkillVersionService versions = new SkillVersionServiceImpl(
                session.getMapper(SkillVersionMapper.class),
                session.getMapper(SkillVersionFileMapper.class),
                session.getMapper(SkillVersionDependencyMapper.class),
                session.getMapper(SkillMapper.class),
                session.getMapper(SkillResourceMapper.class),
                visibility,
                catalog,
                session.getMapper(SkillReleaseMapper.class), baselines,
                null);
        return new SkillAdminHarness(jdbc, admin, imports, versions, baselines, visibility, readOnly(dataSource), session);
    }

    void user(long id, Long directoryId, long departmentId, boolean admin) {
        jdbc.update("INSERT INTO app_user (id, is_deleted, is_admin, mantianxing_user_id) VALUES (?, 0, ?, ?)",
                id, admin ? 1 : 0, directoryId);
        if (directoryId != null) {
            jdbc.update("""
                    INSERT INTO app_directory_user (source_id, department_id, status, is_deleted)
                    VALUES (?, ?, '0', 0)
                    """, directoryId, departmentId);
        }
    }

    void department(long id, Long parentId, String name) {
        jdbc.update("""
                INSERT INTO app_directory_department (source_id, parent_id, name, status, is_deleted)
                VALUES (?, ?, ?, '0', 0)
                """, id, parentId, name);
    }

    <T> T mapper(Class<T> type) { return session.getMapper(type); }

    int bindings() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_skill", Integer.class);
        return count == null ? 0 : count;
    }

    @Override
    public void close() {
        repository.close();
    }

    private static void directory(JdbcTemplate jdbc) {
        jdbc.execute("""
                CREATE TABLE app_user (
                    id BIGINT PRIMARY KEY,
                    name VARCHAR(128) NULL,
                    is_deleted INT NOT NULL DEFAULT 0,
                    is_admin INT NOT NULL DEFAULT 0,
                    mantianxing_user_id BIGINT NULL
                )
                """);
        jdbc.execute("""
                CREATE TABLE app_directory_department (
                    source_id BIGINT PRIMARY KEY,
                    parent_id BIGINT NULL,
                    name VARCHAR(30) NULL,
                    status CHAR(1) NULL,
                    is_deleted INT NOT NULL DEFAULT 0
                )
                """);
        jdbc.execute("""
                CREATE TABLE app_directory_user (
                    source_id BIGINT PRIMARY KEY,
                    department_id BIGINT NULL,
                    status CHAR(1) NULL,
                    is_deleted INT NOT NULL DEFAULT 0
                )
                """);
    }

    private static SqlSession session(DataSource dataSource) {
        MybatisConfiguration configuration = new MybatisConfiguration(new Environment(
                "skill-admin", new org.mybatis.spring.transaction.SpringManagedTransactionFactory(), dataSource));
        GlobalConfig globalConfig = new GlobalConfig();
        globalConfig.setBanner(false);
        globalConfig.setMetaObjectHandler(new MybatisPlusMetaObjectHandler());
        globalConfig.setDbConfig(new GlobalConfig.DbConfig());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setLocalCacheScope(LocalCacheScope.STATEMENT);
        configuration.addInterceptor(MybatisPages.interceptor());
        configuration.addMapper(SkillMapper.class);
        configuration.addMapper(SkillResourceMapper.class);
        configuration.addMapper(AgentSkillMapper.class);
        configuration.addMapper(AgentSkillConfigMapper.class);
        configuration.addMapper(SkillReleaseMapper.class);
        configuration.addMapper(SkillManagementMapper.class);
        configuration.addMapper(SkillVersionMapper.class);
        configuration.addMapper(SkillVersionFileMapper.class);
        configuration.addMapper(SkillVersionDependencyMapper.class);
        configuration.addMapper(SkillImportMapper.class);
        configuration.addMapper(UserMapper.class);
        configuration.addMapper(DirectoryUserMapper.class);
        configuration.addMapper(DirectoryDepartmentMapper.class);
        SqlSessionFactory factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
        return new org.mybatis.spring.SqlSessionTemplate(factory);
    }

    private static JdbcAgentSkillRepository readOnly(DataSource dataSource) {
        return new JdbcAgentSkillRepository(dataSource, SkillJdbc.dialect(dataSource), false);
    }
}
