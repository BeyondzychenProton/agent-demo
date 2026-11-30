package com.beyondzy.demo.mapper.permission;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.beyondzy.demo.domain.permission.PermissionRuleBean;

import org.apache.ibatis.annotations.Mapper;

/** 部门Skill授权访问。 */
@Mapper
public interface PermissionRuleMapper extends BaseMapper<PermissionRuleBean> {}
