package com.beyondzy.demo.service.knowledge;

import com.beyondzy.demo.contract.PageResult;
import com.beyondzy.demo.contract.knowledge.KnowledgeView.*;
import java.util.List;

/** 管理端的八个操作。actor 来自当前登录会话，每次验证管理员身份。 */
public interface KnowledgeAdminService {
    record Draft(Long revision, Allow allow, Exclude exclude, List<String> skillIds,
                 List<String> confirmedLastUnbindSkillIds) {}

    PageResult<Item> list(long actor, String keyword, String status, int page, int size);
    Sources sources(long actor, String keyword, int page, int size);
    List<Adoption> adopt(long actor, List<String> datasetIds);
    Detail detail(long actor, long id);
    Preview preview(long actor, long id, Draft draft);
    Detail configure(long actor, long id, Draft draft);
    Detail enabled(long actor, long id, Long revision, Boolean enabled);
    Withdrawal withdraw(long actor, long id, Long revision, List<String> confirmedLastUnbindSkillIds);
}
