package com.beyondzy.demo.mapper.chat;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.beyondzy.demo.domain.chat.ChatShareBean;
import org.apache.ibatis.annotations.Mapper;
/** 分享业务表访问。 */
@Mapper public interface ChatShareMapper extends BaseMapper<ChatShareBean> {}
