package com.beyondzy.demo.mapper.session;

import com.beyondzy.demo.domain.session.AgentSessionBean;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Select;

/** 用户会话目录 Mapper。对应表：agent_session。 */
@Mapper
public interface AgentSessionMapper {
    /** 幂等登记会话，避免重复打开同一日志时产生冲突。 */
    @Insert("INSERT IGNORE INTO agent_session(user_id, agent_id, session_id, gmt_create, gmt_modified) "
            + "VALUES (#{userId}, #{agentId}, #{sessionId}, #{now}, #{now})")
    int insertIfAbsent(@Param("userId") long userId, @Param("agentId") String agentId,
                       @Param("sessionId") String sessionId, @Param("now") LocalDateTime now);

    /** 按创建时间倒序列出指定用户的会话。 */
    @Select("SELECT id, user_id, agent_id, session_id, gmt_create, gmt_modified FROM agent_session "
            + "WHERE user_id = #{userId} ORDER BY gmt_create DESC")
    @Results(id = "agentSessionRow", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "user_id", property = "userId"),
            @Result(column = "agent_id", property = "agentId"),
            @Result(column = "session_id", property = "sessionId"),
            @Result(column = "gmt_create", property = "gmtCreate"),
            @Result(column = "gmt_modified", property = "gmtModified")
    })
    List<AgentSessionBean> findByUserId(@Param("userId") long userId);

    /** 旧联合键允许多个归属，只取两条即可识别冲突，不能按用户或 Agent 预过滤。 */
    @Select("SELECT id, user_id, agent_id, session_id, gmt_create, gmt_modified FROM agent_session "
            + "WHERE session_id = #{sessionId} LIMIT 2")
    @org.apache.ibatis.annotations.ResultMap("agentSessionRow")
    List<AgentSessionBean> findOwners(@Param("sessionId") String sessionId);

    /** 查询会话归属用户；不存在时返回 null。 */
    @Select("SELECT user_id FROM agent_session WHERE agent_id = #{agentId} AND session_id = #{sessionId} LIMIT 1")
    Long findUserId(@Param("agentId") String agentId, @Param("sessionId") String sessionId);

    /** 与单会话读取一致，允许未登记的旧日志，发现任何其他归属则拒绝这一批。 */
    @Select("""
            <script>
            SELECT 1 FROM agent_session
            WHERE agent_id = #{agentId} AND user_id != #{userId} AND session_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            LIMIT 1
            </script>
            """)
    Integer findOwnershipConflict(@Param("userId") long userId, @Param("agentId") String agentId,
                                  @Param("ids") List<String> ids);

    String OWNER = "user_id=#{userId} AND agent_id=#{agentId} AND session_id=#{sessionId}";
    String FIELDS = "s.session_id AS sessionId, s.title, s.title_source AS titleSource, "
            + "s.title_version AS titleVersion, s.gmt_create AS gmtCreate, s.last_message_time AS lastMessageTime, "
            + "s.is_pinned AS pinned, s.is_hidden AS hidden";

    /** 先按用户和 Agent 隔离，再沿联合索引续读。冲突检查只涉及当前返回行。 */
    @Select("""
            <script>
            SELECT
            """ + FIELDS + """
            , EXISTS(SELECT 1 FROM agent_session o WHERE o.agent_id=s.agent_id
              AND o.session_id=s.session_id AND o.user_id!=s.user_id) AS ownershipConflict
            FROM agent_session s
            WHERE s.user_id=#{userId} AND s.agent_id=#{agentId} AND s.is_hidden=0 AND s.last_message_time IS NOT NULL
            <if test="time != null">
              AND (s.is_pinned &lt; #{pin} OR (s.is_pinned=#{pin} AND
                (s.last_message_time &lt; #{time} OR (s.last_message_time=#{time} AND s.session_id &lt; #{id}))))
            </if>
            ORDER BY s.is_pinned DESC, s.last_message_time DESC, s.session_id DESC LIMIT #{size}
            </script>
            """)
    List<AgentSessionBean> page(long userId, String agentId, int pin, LocalDateTime time, String id, int size);

    @Select("SELECT " + FIELDS + " FROM agent_session s WHERE " + OWNER)
    AgentSessionBean row(long userId, String agentId, String sessionId);

    @Select("SELECT session_id AS sessionId, is_pinned AS pinned, is_hidden AS hidden FROM agent_session "
            + "WHERE user_id=#{userId} AND agent_id=#{agentId} AND (is_pinned=1 OR is_hidden=1)")
    List<AgentSessionBean> preferences(long userId, String agentId);

    /** 旧请求重放不能刷新时间，首问也不能覆盖先到的自动或手动标题。 */
    @Update("UPDATE agent_session SET title=COALESCE(title,#{preview}), "
            + "title_version=CASE WHEN title_version=0 THEN 1 ELSE title_version END, "
            + "last_message_time=#{time}, gmt_modified=#{now} WHERE " + OWNER
            + " AND (last_message_time IS NULL OR last_message_time < #{time})")
    int accepted(long userId, String agentId, String sessionId, String preview, LocalDateTime time, LocalDateTime now);

    @Update("UPDATE agent_session SET is_pinned=#{pin}, gmt_modified=#{now} WHERE " + OWNER + " AND is_hidden=0")
    int pin(long userId, String agentId, String sessionId, int pin, LocalDateTime now);

    @Update("UPDATE agent_session SET is_hidden=1, is_pinned=0, gmt_modified=#{now} WHERE " + OWNER)
    int hide(long userId, String agentId, String sessionId, LocalDateTime now);

    @Update("UPDATE agent_session SET title_generation_attempted=1, gmt_modified=#{now} WHERE " + OWNER
            + " AND title_generation_attempted=0 AND title_source=0")
    int claim(long userId, String agentId, String sessionId, LocalDateTime now);

    @Update("UPDATE agent_session SET title=#{title}, title_source=#{source}, title_version=title_version+1, "
            + "gmt_modified=#{now} WHERE " + OWNER + " AND (#{source}=2 OR title_source=0)")
    int name(long userId, String agentId, String sessionId, String title, int source, LocalDateTime now);
}
