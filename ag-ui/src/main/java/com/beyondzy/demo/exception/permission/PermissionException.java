package com.beyondzy.demo.exception.permission;

/** 权限配置的参数、冲突和准入错误。 */
public class PermissionException extends RuntimeException {
    private final int status;

    public PermissionException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
