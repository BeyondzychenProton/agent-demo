package com.beyondzy.demo.mapper.knowledge;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.beyondzy.demo.domain.knowledge.KnowledgeSkillBean;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface KnowledgeSkillMapper extends BaseMapper<KnowledgeSkillBean> {
    default List<KnowledgeSkillBean> byBases(Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return selectList(Wrappers.<KnowledgeSkillBean>lambdaQuery().in(KnowledgeSkillBean::getKnowledgeBaseId, ids));
    }

    /** 保留停用、待授权和无访问权的库，供上层区分未绑定和交集为空。 */
    default List<KnowledgeSkillBean> bySkills(Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return selectList(Wrappers.<KnowledgeSkillBean>lambdaQuery().in(KnowledgeSkillBean::getSkillId, ids));
    }
}
