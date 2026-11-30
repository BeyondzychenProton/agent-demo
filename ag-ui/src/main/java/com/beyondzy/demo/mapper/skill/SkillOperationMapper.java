package com.beyondzy.demo.mapper.skill;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.beyondzy.demo.domain.skill.SkillOperationBean;

import org.apache.ibatis.annotations.Mapper;

/** 管理操作快照查询及只追加写入。 */
@Mapper
public interface SkillOperationMapper extends BaseMapper<SkillOperationBean> {}
