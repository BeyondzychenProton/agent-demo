package com.beyondzy.demo.service.skill;

import com.beyondzy.demo.web.skill.res.SkillPackageResponse;

/** 自动解析包与只读工具匹配；预览不改变运行状态。 */
public interface SkillPackageService {
    SkillPackageResponse upload(long actor, String key, String filename, byte[] body);

    SkillPackageResponse preview(long actor, long id);

    SkillPackageResponse detail(String name, boolean draft);

    SkillPackageResponse version(long id);

    String source(long actor, long id, String path);

    SkillPackageResponse commit(
            long actor,
            long id,
            String revision,
            boolean restore,
            String archiveRevision,
            boolean publish);

    SkillPackageResponse publish(long actor, long versionId, String revision);

    void status(long actor, String name, boolean enabled);
}
