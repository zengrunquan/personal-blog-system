package com.blog.dto;

import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotNull;

/**
 * 管理后台用户状态更新请求参数。
 */
public class UserStatusUpdateRequest {

    @NotNull(message = "请指定用户状态")
    @Min(value = 0, message = "用户状态仅支持 0（禁用）或 1（启用）")
    @Max(value = 1, message = "用户状态仅支持 0（禁用）或 1（启用）")
    private Integer status;

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
