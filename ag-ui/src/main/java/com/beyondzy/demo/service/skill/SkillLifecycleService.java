package com.beyondzy.demo.service.skill;

import com.beyondzy.demo.contract.PageResult;
import com.beyondzy.demo.domain.skill.SkillLifecycleBean;
import com.beyondzy.demo.domain.skill.SkillOperationBean;
import com.beyondzy.demo.enums.skill.SkillOperationAction;

import java.util.Map;

/** 技能归档和管理操作历史；调用方负责将业务写入放在同一事务。 */
public interface SkillLifecycleService {
    SkillLifecycleBean state(String name);

    SkillLifecycleBean lock(String name);

    void requireActive(String name);

    void restore(long actor, String name, boolean confirmed, String expectedRevision);

    void archive(long actor, String name);

    void record(
            long actor,
            String name,
            Long version,
            SkillOperationAction action,
            Object before,
            Object after);

    Map<String, Object> snapshot(String name);

    PageResult<SkillOperationBean> operations(String name, int page, int size);
}
