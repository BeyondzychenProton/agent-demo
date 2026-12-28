package com.beyondzy.demo.exception.knowledge;

/** 可直接向管理端展示的知识库业务错误。 */
public final class KnowledgeException extends RuntimeException {
    private final int status;

    public KnowledgeException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() { return status; }

    public static void require(boolean condition, int status, String message) {
        if (!condition) throw new KnowledgeException(status, message);
    }
}
