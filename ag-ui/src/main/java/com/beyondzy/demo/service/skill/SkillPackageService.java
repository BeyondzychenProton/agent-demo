package com.beyondzy.demo.service.skill;

import com.beyondzy.demo.service.skill.view.SkillPackageView;

/** 自动解析包与只读工具匹配；预览不改变运行状态。 */
public interface SkillPackageService {
    SkillPackageView upload(long actor, String key, String filename, byte[] body);

    SkillPackageView preview(long actor, long id);

    SkillPackageView detail(String name, boolean draft);

    SkillPackageView version(long id);

    String source(long actor, long id, String path);

    SkillPackageView commit(
            long actor,
            long id,
            String revision,
            boolean restore,
            String archiveRevision,
            boolean publish);

    SkillPackageView publish(long actor, long versionId, String revision);

    void status(long actor, String name, boolean enabled);
}
