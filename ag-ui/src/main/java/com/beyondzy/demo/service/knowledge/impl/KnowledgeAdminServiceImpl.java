package com.beyondzy.demo.service.knowledge.impl;

import static com.beyondzy.demo.exception.knowledge.KnowledgeException.require;
import static com.beyondzy.demo.service.knowledge.impl.KnowledgeConfiguration.*;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.beyondzy.demo.contract.PageResult;
import com.beyondzy.demo.contract.Pages;
import com.beyondzy.demo.contract.knowledge.KnowledgeView.*;
import com.beyondzy.demo.domain.knowledge.KnowledgeBaseBean;
import com.beyondzy.demo.domain.knowledge.KnowledgeOperationBean;
import com.beyondzy.demo.exception.knowledge.KnowledgeException;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAdminMapper;
import com.beyondzy.demo.mapper.knowledge.KnowledgeBaseMapper;
import com.beyondzy.demo.mapper.knowledge.KnowledgeOperationMapper;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog.Dataset;
import com.beyondzy.demo.service.knowledge.KnowledgeAccessService;
import com.beyondzy.demo.service.knowledge.KnowledgeAdminService;
import com.beyondzy.demo.service.knowledge.KnowledgeSourceService;
import com.beyondzy.demo.support.DbTimes;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 纳管、授权与审计的事务边界。所有远端读取在数据库事务外执行。 */
@Service
public class KnowledgeAdminServiceImpl implements KnowledgeAdminService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final KnowledgeBaseMapper bases;
    private final KnowledgeAdminMapper admin;
    private final KnowledgeOperationMapper audit;
    private final KnowledgeSettings settings;
    private final KnowledgeSourceService source;
    private final KnowledgeAccessService access;
    private final TransactionTemplate read;
    private final TransactionTemplate write;

    public KnowledgeAdminServiceImpl(KnowledgeBaseMapper bases, KnowledgeAdminMapper admin,
            KnowledgeOperationMapper audit, KnowledgeSettings settings, KnowledgeSourceService source,
            KnowledgeAccessService access, PlatformTransactionManager tx) {
        this.bases = bases;
        this.admin = admin;
        this.audit = audit;
        this.settings = settings;
        this.source = source;
        this.access = access;
        read = new TransactionTemplate(tx);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        write = new TransactionTemplate(tx);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    private void authorize(long actor, boolean lock) {
        require(actor > 0 && Objects.equals(admin.administrator(actor, lock), actor), 403, "需要平台管理员权限");
    }

    @Override
    public PageResult<Item> list(long actor, String keyword, String status, int page, int size) {
        authorize(actor, false);
        require(Pages.valid(page, size), 400, "分页参数无效");
        var query = Wrappers.<KnowledgeBaseBean>lambdaQuery().eq(KnowledgeBaseBean::getAdopted, true);
        if (keyword != null && !keyword.isBlank())
            query.apply("(LOCATE({0},name)>0 OR LOCATE({0},kb_key)>0)", keyword.strip());
        String allow = "SELECT 1 FROM ai_knowledge_rule r WHERE r.knowledge_base_id=ai_knowledge_base.id AND r.effect='ALLOW'";
        switch (status) {
            case "ALL" -> {}
            case "DISABLED" -> query.eq(KnowledgeBaseBean::getEnabled, false);
            case "PENDING" -> query.eq(KnowledgeBaseBean::getEnabled, true).notExists(allow);
            case "ENABLED" -> query.eq(KnowledgeBaseBean::getEnabled, true).exists(allow);
            default -> throw new KnowledgeException(400, "知识库状态无效");
        }
        query.orderByDesc(KnowledgeBaseBean::getId);
        var first = bases.selectPage(new Page<>(page, size, false), query);
        var ids = first.getRecords().stream().map(KnowledgeBaseBean::getId).toList();
        if (!ids.isEmpty()) source.refresh(ids);
        // 刷新期间可能发生停用或取消纳管。重新按同一快照取分页、总数和关系。
        return read.execute(tx -> {
            authorize(actor, false);
            var result = bases.selectPage(new Page<>(page, size), query);
            return new PageResult<>(settings.items(result.getRecords()), result.getTotal(), page, size);
        });
    }

    @Override
    public Sources sources(long actor, String keyword, int page, int size) {
        authorize(actor, false);
        require(Pages.valid(page, size), 400, "分页参数无效");
        var data = source.page(keyword, page, size);
        authorize(actor, false);
        var local = localByIdentity(data);
        var rows = data.stream().map(d -> {
            var row = local.get(identity(d));
            return new Source(d.datasetId(), d.name(), d.description(), d.documentCount(),
                    d.sourceUpdatedAt(), row != null && row.getAdopted());
        }).toList();
        return new Sources(rows, page, size, rows.size() == size);
    }

    private record Identity(String source, String tenant, String dataset) {}

    private static Identity identity(Dataset d) {
        return new Identity(d.sourceKey(), d.tenantId(), d.datasetId());
    }

    private Map<Identity, KnowledgeBaseBean> localByIdentity(List<Dataset> data) {
        if (data.isEmpty()) return Map.of();
        return bases.selectList(Wrappers.<KnowledgeBaseBean>lambdaQuery()
                .eq(KnowledgeBaseBean::getSourceKey, data.getFirst().sourceKey())
                .in(KnowledgeBaseBean::getDatasetId, data.stream().map(Dataset::datasetId).toList()))
                .stream().collect(Collectors.toMap(
                        r -> new Identity(r.getSourceKey(), r.getTenantId(), r.getDatasetId()), Function.identity()));
    }

    @Override
    public List<Adoption> adopt(long actor, List<String> datasetIds) {
        authorize(actor, false);
        require(datasetIds != null && !datasetIds.isEmpty(), 400, "请选择知识库");
        var ids = new TreeSet<String>();
        for (var id : datasetIds) {
            require(id != null && !id.isBlank() && id.equals(id.strip()) && id.length() <= 128, 400, "源库 ID 无效");
            ids.add(id);
        }
        require(ids.size() <= 100, 400, "一次最多纳管 100 个库");
        List<Dataset> data;
        try {
            data = source.verifySelection(ids);
        } catch (IllegalArgumentException unavailable) {
            throw new KnowledgeException(409, "部分知识库已不可用，请刷新目录");
        }
        var rows = data.stream().map(d -> candidate(actor, d)).toList();
        return write.execute(tx -> {
            authorize(actor, true);
            // 同一批按源库 ID 排序争用唯一键。随机标识只在插入时落库，用于区分并发首次纳管。
            admin.reserve(rows);
            var local = localByIdentity(data);
            settings.ensureCleared(data.stream().map(d -> local.get(identity(d)))
                    .filter(r -> r != null && !r.getAdopted()).map(KnowledgeBaseBean::getId).toList());
            var results = new ArrayList<Adoption>();
            for (int i = 0; i < data.size(); i++) {
                var existing = local.get(identity(data.get(i)));
                var candidate = rows.get(i);
                require(existing != null, 409, "来源身份冲突，请重新加载");
                String outcome;
                if (candidate.getKbKey().equals(existing.getKbKey())) {
                    outcome = "CREATED";
                    appendAudit(actor, existing, "ADOPT", EMPTY, EMPTY, List.of());
                } else if (existing.getAdopted()) {
                    outcome = "EXISTING";
                } else {
                    require(admin.readopt(existing.getId(), candidate) == 1, 409, "知识库状态已变化");
                    existing.setRevision(existing.getRevision() + 1);
                    outcome = "REUSED";
                    appendAudit(actor, existing, "READOPT", EMPTY, EMPTY, List.of());
                }
                results.add(new Adoption(existing.getId().toString(), existing.getKbKey(), existing.getDatasetId(), outcome));
            }
            return List.copyOf(results);
        });
    }

    private static KnowledgeBaseBean candidate(long actor, Dataset data) {
        var row = new KnowledgeBaseBean();
        row.setKbKey("kb_" + UUID.randomUUID().toString().replace("-", ""));
        row.setSourceKey(data.sourceKey());
        row.setTenantId(data.tenantId());
        row.setDatasetId(data.datasetId());
        row.setName(data.name());
        row.setDescription(data.description());
        row.setDocumentCount(data.documentCount());
        row.setSourceUpdatedAt(data.sourceUpdatedAt());
        row.setRefreshedAt(DbTimes.now());
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        return row;
    }

    @Override
    public Detail detail(long actor, long id) {
        return read.execute(tx -> {
            authorize(actor, false);
            var base = adopted(id, false);
            return detail(base, settings.current(id));
        });
    }

    private Detail detail(KnowledgeBaseBean base, KnowledgeConfiguration config) {
        return new Detail(config.item(base), settings.invalid(config));
    }

    @Override
    public Preview preview(long actor, long id, Draft draft) {
        return read.execute(tx -> {
            authorize(actor, false);
            var base = adopted(id, false);
            var config = parse(draft);
            if (draft.revision() != null) version(base, draft.revision());
            var preview = access.preview(config.beans());
            var departments = preview.departments().stream().map(d ->
                    new DepartmentCount(Long.toString(d.departmentId()), d.name(), d.count())).toList();
            return new Preview(base.getRevision(), preview.hasAllow(), preview.total(), departments,
                    settings.invalid(config), settings.previewImpact(id, settings.current(id), config));
        });
    }

    @Override
    public Detail configure(long actor, long id, Draft draft) {
        return write.execute(tx -> {
            authorize(actor, true);
            var base = adopted(id, true);
            var after = parse(draft);
            version(base, draft.revision());
            var before = settings.current(id);
            if (!before.equals(after)) {
                var last = settings.replace(id, before, after, draft.confirmedLastUnbindSkillIds());
                advance(actor, base, true, base.getEnabled());
                appendAudit(actor, base, "CONFIGURE", before, after, last);
            }
            return detail(base, after);
        });
    }

    @Override
    public Detail enabled(long actor, long id, Long revision, Boolean enabled) {
        return write.execute(tx -> {
            authorize(actor, true);
            var base = adopted(id, true);
            version(base, revision);
            require(enabled != null, 400, "缺少启用状态");
            var config = settings.current(id);
            if (!enabled.equals(base.getEnabled())) {
                advance(actor, base, true, enabled);
                appendAudit(actor, base, enabled ? "ENABLE" : "DISABLE", config, config, List.of());
            }
            return detail(base, config);
        });
    }

    @Override
    public Withdrawal withdraw(long actor, long id, Long revision, List<String> confirmed) {
        return write.execute(tx -> {
            authorize(actor, true);
            var base = adopted(id, true);
            version(base, revision);
            var before = settings.current(id);
            var last = settings.replace(id, before, EMPTY, confirmed);
            advance(actor, base, false, false);
            appendAudit(actor, base, "WITHDRAW", before, EMPTY, last);
            return new Withdrawal(Long.toString(id), base.getRevision(), before.rules().size(), strings(before.skills()), last);
        });
    }

    private KnowledgeBaseBean adopted(long id, boolean lock) {
        require(id > 0, 400, "知识库 ID 无效");
        var query = Wrappers.<KnowledgeBaseBean>lambdaQuery().eq(KnowledgeBaseBean::getId, id);
        if (lock) query.last("FOR UPDATE");
        var row = bases.selectOne(query);
        require(row != null && row.getAdopted(), 404, "知识库不存在或已取消纳管");
        return row;
    }

    private static void version(KnowledgeBaseBean base, Long revision) {
        require(revision != null && revision > 0, 400, "缺少有效的配置版本");
        require(revision.equals(base.getRevision()), 409, "配置已变化，请重新加载");
    }

    private void advance(long actor, KnowledgeBaseBean base, boolean adopted, boolean enabled) {
        require(admin.advance(base.getId(), base.getRevision(), actor, adopted, enabled) == 1,
                409, "配置已变化，请重新加载");
        base.setRevision(base.getRevision() + 1);
        base.setAdopted(adopted);
        base.setEnabled(enabled);
    }

    /** 差异只保存规则、稳定 ID 和最后解绑影响，操作类型记录开关与纳管状态变化。 */
    private void appendAudit(long actor, KnowledgeBaseBean base, String type, KnowledgeConfiguration before,
                        KnowledgeConfiguration after, List<String> last) {
        var row = new KnowledgeOperationBean();
        row.setActorId(actor);
        row.setKnowledgeBaseId(base.getId());
        row.setOperationType(type);
        row.setRevision(base.getRevision());
        try {
            row.setChangesJson(JSON.writeValueAsString(Map.of("added", after.minus(before),
                    "removed", before.minus(after), "lastUnbindSkillIds", last)));
        } catch (JsonProcessingException error) {
            throw new KnowledgeException(500, "无法生成知识库操作记录");
        }
        require(audit.append(row) == 1, 500, "知识库操作记录保存失败");
    }
}
