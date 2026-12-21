package com.blog.media.model;

/** 媒体资产状态机；保护状态明确排除在自动物理删除之外。 */
public enum MediaStatus {
    TEMP,
    ACTIVE,
    DELETE_PENDING,
    DELETING,
    DELETE_FAILED,
    DELETED,
    LEGACY_PROTECTED,
    MISSING_BINARY;

    /**
     * 判断当前状态是否允许被业务请求引用。
     * <p>
     * 资产一旦进入 {@link #DELETING}、{@link #DELETE_FAILED} 或 {@link #DELETED}，
     * 即进入不可逆的删除隔离或终态，永久禁止再被业务引用或恢复为 {@link #ACTIVE}，
     * 避免超时认领恢复后旧清理线程误删已被重新引用的物理文件。
     *
     * @return 允许业务引用返回 {@code true}，否则返回 {@code false}
     */
    public boolean isReferenceable() {
        return this != DELETING && this != DELETE_FAILED && this != DELETED;
    }

    /**
     * 判断当前状态在建立业务引用时是否需要被重新激活为 {@link #ACTIVE}。
     *
     * @return 仅 {@link #TEMP} 与 {@link #DELETE_PENDING} 返回 {@code true}
     */
    public boolean shouldActivateOnReference() {
        return this == TEMP || this == DELETE_PENDING;
    }
}
