package com.beyondzy.demo.service.permission;

import com.beyondzy.demo.contract.PageResult;
import com.beyondzy.demo.web.permission.req.*;
import com.beyondzy.demo.web.permission.res.PermissionResponse.*;

/** 用户权限配置、预览与审计；每次写入在事务内重验管理员身份。 */
public interface PermissionAdminService {
    Snapshot snapshot(long actorId);

    void saveUser(long actorId, long userId, SaveUserPermissionRequest request);

    Preview preview(long actorId, Long ruleId, SaveDepartmentPermissionRequest request);

    void saveRule(long actorId, Long ruleId, SaveDepartmentPermissionRequest request);

    void revoke(long actorId, long ruleId, String expectedRevision, String reason);

    PageResult<Change> history(long actorId, String type, int page, int size);
}
