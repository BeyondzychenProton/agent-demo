package com.beyondzy.demo.service.permission;

import com.beyondzy.demo.contract.PageResult;
import com.beyondzy.demo.service.permission.PermissionCommands.*;
import com.beyondzy.demo.contract.permission.PermissionView.*;

/** 用户权限配置、预览与审计；每次写入在事务内重验管理员身份。 */
public interface PermissionAdminService {
    Snapshot snapshot(long actorId);

    void saveUser(long actorId, long userId, SaveUser request);

    Preview preview(long actorId, Long ruleId, SaveDepartment request);

    void saveRule(long actorId, Long ruleId, SaveDepartment request);

    void revoke(long actorId, long ruleId, String expectedRevision, String reason);

    PageResult<Change> history(long actorId, String type, int page, int size);
}
