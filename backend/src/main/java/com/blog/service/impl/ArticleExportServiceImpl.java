package com.blog.service.impl;

import com.blog.entity.Article;
import com.blog.service.ArticleExportService;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Objects;

/**
 * 文章 CSV / Excel（{@code .xlsx}）导出服务实现类。
 * <p>
 * 针对历史问题 10.8：CSV 全程仅通过单一 {@link OutputStream} 写入 UTF-8 BOM 与正文字节，
 * 对 {@code =}、{@code +}、{@code -}、{@code @}、{@code \t}、{@code \r} 开头单元格做前置单引号防护；
 * Excel 使用 Apache POI {@link XSSFWorkbook} 生成无公式执行的纯文本/数值单元格，并显式设置列宽以兼容无字体容器环境。
 */
@Service
public class ArticleExportServiceImpl implements ArticleExportService {

    private static final byte[] UTF8_BOM = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final String[] HEADERS = {"ID", "标题", "作者", "分类", "浏览次数", "状态", "创建时间"};
    private static final int[] COLUMN_WIDTH_CHARS = {10, 42, 18, 18, 12, 12, 22};
    private static final DateTimeFormatter EXPORT_TIME_FORMATTER = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.of("Asia/Shanghai"));

    @Override
    public void writeCsv(List<Article> articles, OutputStream outputStream) throws IOException {
        Objects.requireNonNull(outputStream, "outputStream 不能为空");
        List<Article> rows = articles == null ? Collections.emptyList() : articles;

        // 仅使用同一 OutputStream 写出 UTF-8 BOM 与后续 UTF-8 文本，彻底杜绝混用 getWriter 导致 IllegalStateException。
        outputStream.write(UTF8_BOM);
        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(outputStream, StandardCharsets.UTF_8));
        writer.write(String.join(",", HEADERS));
        writer.write("\r\n");

        for (Article article : rows) {
            if (article == null) {
                continue;
            }
            int id = article.getId() == null ? 0 : article.getId();
            int viewCount = article.getViewCount() == null ? 0 : article.getViewCount();
            writer.write(Integer.toString(id));
            writer.write(',');
            writer.write(formatCsvCell(article.getTitle()));
            writer.write(',');
            writer.write(formatCsvCell(resolveAuthor(article)));
            writer.write(',');
            writer.write(formatCsvCell(article.getCategoryName()));
            writer.write(',');
            writer.write(Integer.toString(viewCount));
            writer.write(',');
            writer.write(formatCsvCell(formatStatus(article.getStatus())));
            writer.write(',');
            writer.write(formatCsvCell(formatTime(article.getCreateTime())));
            writer.write("\r\n");
        }
        writer.flush();
        outputStream.flush();
    }

    @Override
    public void writeExcel(List<Article> articles, OutputStream outputStream) throws IOException {
        Objects.requireNonNull(outputStream, "outputStream 不能为空");
        List<Article> rows = articles == null ? Collections.emptyList() : articles;

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("文章列表");
            CellStyle headerStyle = createHeaderStyle(workbook);
            CellStyle textStyle = createBodyStyle(workbook, HorizontalAlignment.LEFT);
            CellStyle numberStyle = createBodyStyle(workbook, HorizontalAlignment.RIGHT);
            CellStyle centerStyle = createBodyStyle(workbook, HorizontalAlignment.CENTER);

            Row headerRow = sheet.createRow(0);
            headerRow.setHeightInPoints(24f);
            for (int col = 0; col < HEADERS.length; col++) {
                Cell cell = headerRow.createCell(col);
                cell.setCellValue(HEADERS[col]);
                cell.setCellStyle(headerStyle);
                // 显式指定列宽，避免在精简 Linux Docker 无 fontconfig 环境中调用 autoSizeColumn 失败。
                sheet.setColumnWidth(col, COLUMN_WIDTH_CHARS[col] * 256);
            }

            int rowIndex = 1;
            for (Article article : rows) {
                if (article == null) {
                    continue;
                }
                Row row = sheet.createRow(rowIndex++);
                row.setHeightInPoints(20f);

                Cell idCell = row.createCell(0);
                idCell.setCellValue(article.getId() == null ? 0 : article.getId());
                idCell.setCellStyle(numberStyle);

                Cell titleCell = row.createCell(1);
                titleCell.setCellValue(safeExcelText(article.getTitle()));
                titleCell.setCellStyle(textStyle);

                Cell authorCell = row.createCell(2);
                authorCell.setCellValue(safeExcelText(resolveAuthor(article)));
                authorCell.setCellStyle(textStyle);

                Cell categoryCell = row.createCell(3);
                categoryCell.setCellValue(safeExcelText(article.getCategoryName()));
                categoryCell.setCellStyle(textStyle);

                Cell viewCountCell = row.createCell(4);
                viewCountCell.setCellValue(article.getViewCount() == null ? 0 : article.getViewCount());
                viewCountCell.setCellStyle(numberStyle);

                Cell statusCell = row.createCell(5);
                statusCell.setCellValue(formatStatus(article.getStatus()));
                statusCell.setCellStyle(centerStyle);

                Cell createTimeCell = row.createCell(6);
                createTimeCell.setCellValue(formatTime(article.getCreateTime()));
                createTimeCell.setCellStyle(centerStyle);
            }

            workbook.write(outputStream);
            outputStream.flush();
        }
    }

    /**
     * 对单个 CSV 文本单元格进行换行清理、公式注入首字符防护与 RFC 4180 双引号包裹。
     *
     * @param raw 原始文本
     * @return 安全 CSV 单元格文本
     */
    static String formatCsvCell(String raw) {
        if (raw == null) {
            return "\"\"";
        }
        String sanitized = raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ');
        if (isDangerousFormulaStart(sanitized)) {
            sanitized = "'" + sanitized;
        }
        String escaped = sanitized.replace("\"", "\"\"");
        return "\"" + escaped + "\"";
    }

    private static boolean isDangerousFormulaStart(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        char first = value.charAt(0);
        if (isFormulaTrigger(first)) {
            return true;
        }
        // 即使前导为空格，首个非空白字符若是公式触发符，在部分表格软件中仍可能被解释为公式。
        String trimmedLeading = value.stripLeading();
        return !trimmedLeading.isEmpty() && isFormulaTrigger(trimmedLeading.charAt(0));
    }

    private static boolean isFormulaTrigger(char ch) {
        return ch == '=' || ch == '+' || ch == '-' || ch == '@' || ch == '\t' || ch == '\r';
    }

    private static String safeExcelText(String raw) {
        return raw == null ? "" : raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ');
    }

    private static String resolveAuthor(Article article) {
        if (article.getAuthorNickname() != null && !article.getAuthorNickname().isBlank()) {
            return article.getAuthorNickname();
        }
        return article.getAuthorName() == null ? "" : article.getAuthorName();
    }

    private static String formatStatus(Integer status) {
        return Integer.valueOf(1).equals(status) ? "已发布" : "草稿";
    }

    private static String formatTime(Date date) {
        return date == null ? "" : EXPORT_TIME_FORMATTER.format(date.toInstant());
    }

    private static CellStyle createHeaderStyle(XSSFWorkbook workbook) {
        CellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setBold(true);
        font.setFontHeightInPoints((short) 11);
        style.setFont(font);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        style.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        applyThinBorders(style);
        return style;
    }

    private static CellStyle createBodyStyle(XSSFWorkbook workbook, HorizontalAlignment alignment) {
        CellStyle style = workbook.createCellStyle();
        style.setAlignment(alignment);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        applyThinBorders(style);
        return style;
    }

    private static void applyThinBorders(CellStyle style) {
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
    }
}
