package com.beyondzy.demo.mapper.permission;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.beyondzy.demo.domain.permission.PermissionUserBean;

import org.apache.ibatis.annotations.Mapper;

/** 个人Skill配置访问。 */
@Mapper
public interface PermissionUserMapper extends BaseMapper<PermissionUserBean> {}
