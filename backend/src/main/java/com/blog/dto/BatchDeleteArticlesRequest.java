package com.blog.dto;

import javax.validation.constraints.NotEmpty;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Positive;
import java.util.List;

/**
 * 管理后台文章批量删除请求参数（配合 10.16 严格校验正整数 ID 列表）。
 */
public class BatchDeleteArticlesRequest {

    @NotEmpty(message = "请选择要删除的文章")
    private List<
            @NotNull(message = "批量删除文章 ID 必须全部为正整数")
            @Positive(message = "批量删除文章 ID 必须全部为正整数")
            Integer> ids;

    public List<Integer> getIds() {
        return ids;
    }

    public void setIds(List<Integer> ids) {
        this.ids = ids;
    }
}
