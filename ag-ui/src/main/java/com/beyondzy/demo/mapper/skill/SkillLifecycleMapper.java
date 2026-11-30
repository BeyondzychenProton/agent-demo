package com.beyondzy.demo.mapper.skill;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.beyondzy.demo.domain.skill.SkillLifecycleBean;

import org.apache.ibatis.annotations.*;

/** 同一标识的归档、恢复、导入提交与发布使用相同的行锁。 */
@Mapper
public interface SkillLifecycleMapper extends BaseMapper<SkillLifecycleBean> {
    @Insert(
            "INSERT INTO ai_skill_lifecycle (skill_name, archived_flag, revision, gmt_create,"
                + " gmt_modified) VALUES (#{name}, '0', 0, CURRENT_TIMESTAMP(3),"
                + " CURRENT_TIMESTAMP(3)) ON DUPLICATE KEY UPDATE skill_name = VALUES(skill_name)")
    void ensure(@Param("name") String name);

    @Select("SELECT * FROM ai_skill_lifecycle WHERE skill_name = #{name} FOR UPDATE")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    SkillLifecycleBean lock(@Param("name") String name);
}
