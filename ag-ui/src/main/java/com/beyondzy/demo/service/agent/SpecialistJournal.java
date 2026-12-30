package com.beyondzy.demo.service.agent;

import com.beyondzy.demo.mapper.agent.JournalObjects;
import com.beyondzy.demo.mapper.agent.SpecialistMapper;
import com.beyondzy.demo.mapper.agent.SpecialistMapper.Work;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.session.*;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 只替换岗位日志的底层对象存储。主会话、Inbox 格式和运行写租约仍归原实现。 */
final class SpecialistJournal implements SessionLogStore {
    private final SpecialistMapper mapper;
    private final boolean pinned;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate admission;

    SpecialistJournal(SpecialistMapper mapper, DataSource source, String mode) {
        this.mapper = mapper;
        pinned = mapper.storageColumn() == 1;
        if ("local".equals(mode)) {
            jdbc = null;
            admission = null;
        } else if ("mysql".equals(mode) && pinned) {
            jdbc = new JdbcTemplate(source);
            jdbc.queryForList("SELECT work_id,object_path,object_version,payload FROM ai_specialist_journal LIMIT 0");
            admission = new TransactionTemplate(new DataSourceTransactionManager(source));
            admission.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
            admission.setIsolationLevel(TransactionTemplate.ISOLATION_READ_COMMITTED);
        } else {
            throw new IllegalStateException("岗位日志仅支持 local 或已完成 V31 的 mysql");
        }
    }

    boolean shared() { return jdbc != null; }

    void register(Work work) {
        if (shared()) mapper.registerShared(work);
        else mapper.register(work);
    }

    void requireStore(String workId) {
        if (pinned && !(shared() ? "mysql" : "local").equals(mapper.storage(workId)))
            throw new IllegalStateException("岗位日志位置不匹配，请使用原存储恢复");
    }

    <T> T accept(String workId, Supplier<T> command) {
        if (!shared()) return command.get();
        // 只串行化命令校验和 Inbox 接收。调度器在独立线程读取已提交命令，绝不在事务中等待模型。
        return admission.execute(status -> {
            if (!"mysql".equals(mapper.lockWork(workId))) throw SpecialistCatalog.denied();
            return command.get();
        });
    }

    @Override public SessionLog open(SessionKey key, RuntimeContext context) {
        var work = mapper.work(key.sessionId());
        if (!shared() || work == null || !work.agentId().equals(key.agentId())
                || !Long.toString(work.userId()).equals(key.userId())
                || !key.userId().equals(context.getUserId()) || !key.sessionId().equals(context.getSessionId()))
            throw SpecialistCatalog.denied();
        requireStore(work.workId());
        return new JournalSessionLog(new JournalObjects(jdbc, work.workId()), key.storagePath());
    }
}
