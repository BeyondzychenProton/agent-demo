package com.beyondzy.demo.mapper.agent;

import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface SpecialistMapper {
    record Release(String agentId, long revision, String definition, long publishedBy) {}
    record Work(String workId, long userId, String rootId, String agentId) {}

    @Select("""
        SELECT agent_id,revision,definition,published_by FROM ai_specialist_release
        WHERE agent_id=#{id} ORDER BY revision DESC LIMIT 1
        """)
    Release latest(@Param("id") String id);

    @Select("""
        SELECT r.agent_id,r.revision,r.definition,r.published_by FROM ai_specialist_release r
        JOIN (SELECT agent_id,MAX(revision) revision FROM ai_specialist_release GROUP BY agent_id) h
        ON r.agent_id=h.agent_id AND r.revision=h.revision ORDER BY r.agent_id
        """)
    List<Release> current();

    @Insert("""
        INSERT INTO ai_specialist_release(agent_id, revision, definition, published_by)
        VALUES (#{agentId}, #{revision}, #{definition}, #{publishedBy})
        """)
    int publish(Release release);

    @Insert("""
        INSERT INTO ai_agent_skill_config(agent_id,revision,gmt_create,gmt_modified)
        VALUES (#{agentId},0,CURRENT_TIMESTAMP(3),CURRENT_TIMESTAMP(3))
        """)
    int initBindings(@Param("agentId") String agentId);

    @Insert("""
        INSERT INTO ai_specialist_session(work_id,user_id,root_id,agent_id)
        VALUES (#{workId},#{userId},#{rootId},#{agentId})
        ON DUPLICATE KEY UPDATE work_id=work_id
        """)
    void register(Work work);

    @Insert("""
        INSERT INTO ai_specialist_session(work_id,user_id,root_id,agent_id,journal_store)
        VALUES (#{workId},#{userId},#{rootId},#{agentId},'mysql')
        ON DUPLICATE KEY UPDATE work_id=work_id
        """)
    void registerShared(Work work);

    @Select("""
        SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='ai_specialist_session' AND column_name='journal_store'
        """)
    int storageColumn();

    @Select("SELECT journal_store FROM ai_specialist_session WHERE work_id=#{id}")
    String storage(@Param("id") String id);

    @Select("SELECT journal_store FROM ai_specialist_session WHERE work_id=#{id} FOR UPDATE")
    String lockWork(@Param("id") String id);

    @Select("""
        SELECT work_id,user_id,root_id,agent_id FROM ai_specialist_session
        WHERE user_id=#{user} AND root_id=#{root} AND agent_id=#{agent}
        """)
    Work find(@Param("user") long user, @Param("root") String root, @Param("agent") String agent);

    @Select("SELECT work_id,user_id,root_id,agent_id FROM ai_specialist_session WHERE user_id=#{user} AND root_id=#{root} ORDER BY agent_id")
    List<Work> byRoot(@Param("user") long user, @Param("root") String root);

    @Select("SELECT work_id,user_id,root_id,agent_id FROM ai_specialist_session WHERE work_id=#{id}")
    Work work(@Param("id") String id);

    @Select("SELECT work_id,user_id,root_id,agent_id FROM ai_specialist_session WHERE work_id>#{after} ORDER BY work_id LIMIT 100")
    List<Work> page(@Param("after") String after);
}
