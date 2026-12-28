package com.beyondzy.demo.mapper.knowledge;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.beyondzy.demo.domain.knowledge.KnowledgeRuleBean;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface KnowledgeRuleMapper extends BaseMapper<KnowledgeRuleBean> {
    default List<KnowledgeRuleBean> byBases(Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return selectList(Wrappers.<KnowledgeRuleBean>lambdaQuery().in(KnowledgeRuleBean::getKnowledgeBaseId, ids));
    }
}
