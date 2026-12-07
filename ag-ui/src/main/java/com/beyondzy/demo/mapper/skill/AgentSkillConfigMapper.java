package com.beyondzy.demo.mapper.skill;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.beyondzy.demo.domain.skill.AgentSkillConfigBean;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** 智能体技能绑定配置与修订号的并发更新。 */
@Mapper
public interface AgentSkillConfigMapper extends BaseMapper<AgentSkillConfigBean> {
    /** 先锁定配置修订号，再整体替换绑定；事务失败时修订号一起回滚。 */
    @Update("""
            UPDATE ai_agent_skill_config SET revision = revision + 1, updated_by = #{operatorId}, gmt_modified = #{now}
            WHERE agent_id = #{agentId} AND revision = #{expectedRevision}
            """)
    int advanceRevision(@Param("agentId") String agentId, @Param("expectedRevision") long expectedRevision,
            @Param("operatorId") long operatorId, @Param("now") java.time.LocalDateTime now);
}
