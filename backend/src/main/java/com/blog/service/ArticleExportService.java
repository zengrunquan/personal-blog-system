package com.blog.service;

import com.blog.entity.Article;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/**
 * 文章数据导出服务接口。
 * <p>
 * 支持 UTF-8 BOM CSV 单流安全导出（修复 10.8，防护电子表格公式注入）
 * 以及基于 Apache POI {@code XSSFWorkbook} 的 Excel（{@code .xlsx}）报表导出。
 */
public interface ArticleExportService {

    /**
     * 将文章列表以 UTF-8 BOM + RFC 4180 CSV 格式写入指定输出流。
     * <p>
     * 仅使用传入的 {@link OutputStream} 写入字节，严禁混用 {@code response.getWriter()}。
     *
     * @param articles     已查询完成的文章列表
     * @param outputStream 目标字节输出流
     * @throws IOException 输出写入失败
     */
    void writeCsv(List<Article> articles, OutputStream outputStream) throws IOException;

    /**
     * 将文章列表以 Excel（{@code .xlsx}）工作簿格式写入指定输出流。
     *
     * @param articles     已查询完成的文章列表
     * @param outputStream 目标字节输出流
     * @throws IOException 工作簿写出失败
     */
    void writeExcel(List<Article> articles, OutputStream outputStream) throws IOException;
}
