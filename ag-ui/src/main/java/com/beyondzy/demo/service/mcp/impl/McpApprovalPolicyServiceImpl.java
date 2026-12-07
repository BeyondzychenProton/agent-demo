package com.beyondzy.demo.service.mcp.impl;

import com.beyondzy.demo.enums.mcp.McpApprovalPolicy;
import com.beyondzy.demo.enums.mcp.McpCallCode;
import com.beyondzy.demo.exception.mcp.McpCallException;
import com.beyondzy.demo.mapper.mcp.McpServiceMapper;
import com.beyondzy.demo.service.mcp.McpApprovalPolicyService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 使用独立读已提交事务读取策略；缺失或损坏时阻止执行。 */
@Service
public class McpApprovalPolicyServiceImpl implements McpApprovalPolicyService {
    private final McpServiceMapper mapper;
    private final TransactionTemplate read;

    public McpApprovalPolicyServiceImpl(McpServiceMapper mapper, PlatformTransactionManager tx) {
        this.mapper = mapper;
        read = new TransactionTemplate(tx);
        read.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        read.setReadOnly(true);
    }

    @Override
    public McpApprovalPolicy resolve(String provider, String tool) {
        try {
            String value = read.execute(s -> mapper.approvalPolicy(provider, tool));
            return McpApprovalPolicy.valueOf(value);
        } catch (RuntimeException error) {
            throw new McpCallException(McpCallCode.MCP_STATE_UNAVAILABLE,
                    "暂时无法读取工具审批策略，本次未执行");
        }
    }
}
