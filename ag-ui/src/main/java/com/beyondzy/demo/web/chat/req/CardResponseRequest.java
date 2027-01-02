package com.beyondzy.demo.web.chat.req;

import java.util.Map;

public record CardResponseRequest(String request_id,String source_version,String action_id,Map<String,Object> values) {}
