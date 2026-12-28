package com.beyondzy.demo.mapper.knowledge;

import com.beyondzy.demo.domain.knowledge.KnowledgeOperationBean;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface KnowledgeOperationMapper {
    // 配置与审计同一事务追加，禁止通过业务接口更新或删除历史。
    @Insert("""
            INSERT INTO ai_knowledge_operation
              (knowledge_base_id,actor_id,operation_type,revision,changes_json)
            VALUES (#{knowledgeBaseId},#{actorId},#{operationType},#{revision},#{changesJson})
            """)
    int append(KnowledgeOperationBean operation);

    @Select("""
            SELECT * FROM ai_knowledge_operation WHERE knowledge_base_id=#{id}
            ORDER BY revision DESC LIMIT #{limit}
            """)
    List<KnowledgeOperationBean> recent(@Param("id") long id, @Param("limit") int limit);
}
