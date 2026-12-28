package com.beyondzy.demo.service.knowledge;

import com.beyondzy.demo.domain.knowledge.KnowledgeRuleBean;
import java.util.Collection;
import java.util.List;

/** 员工内容权限。账号与 Skill 均须来自服务端，查询失败向上抛出，禁止降级为全库检索。 */
public interface KnowledgeAccessService {
    record DepartmentCount(long departmentId, String name, int count) {}
    record Preview(boolean hasAllow, int total, List<DepartmentCount> departments) {}
    record Target(long baseId, String sourceKey, String tenantId, String datasetId) {}

    /** 仅按授权草稿预估覆盖人数，与知识库开关和 Skill 绑定无关。 */
    Preview preview(Collection<KnowledgeRuleBean> draft);

    /** 普通聊天的可访问库。空集合表示不得外发检索。 */
    List<Target> accessible(long userId);

    /** 查看全文与普通检索采用同一套访问判断。 */
    boolean canRead(long userId, long baseId);

    /** 纠错提示只列出当前可用的候选，不在这里授予检索权限。 */
    java.util.Set<Long> availableSkills(long userId, Collection<Long> candidates);

    /** 只接受本轮已核实的稳定 Skill ID，当前准入失效时终止调用。 */
    List<Target> forSkill(long userId, long skillId);
}
