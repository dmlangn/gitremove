package com.gitmov.model;

public enum RefStatus {
    NOT_PROCESSED("未处理"),
    PREPARING("准备中"),
    PUSHING("推送中"),
    COMPLETED("已完成"),
    RULE_REJECTED("规则拒绝"),
    AUTH_FAILED("认证失败"),
    NETWORK_FAILED("网络失败"),
    CONFLICT("目标冲突"),
    MODIFIED_PENDING_COMMIT("已修改待提交"),
    COMMITTED_PENDING_RETRY("已提交待重试");

    private final String label;
    RefStatus(String label) { this.label = label; }
    public String getLabel() { return label; }
    @Override public String toString() { return label; }
}
