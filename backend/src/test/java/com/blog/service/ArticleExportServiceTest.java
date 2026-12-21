package com.blog.service;

import com.blog.entity.Article;
import com.blog.service.impl.ArticleExportServiceImpl;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文章 CSV（修复 10.8）与 Apache POI Excel（.xlsx）导出单元测试。
 */
class ArticleExportServiceTest {

    private final ArticleExportService exportService = new ArticleExportServiceImpl();

    @Test
    void writeCsvShouldEmitUtf8BomPreventFormulaInjectionAndEscapeQuotesAndNewlines() throws Exception {
        Article formulaArticle = new Article();
        formulaArticle.setId(10);
        formulaArticle.setTitle("=CMD|' /C calc'!A0");
        formulaArticle.setAuthorNickname("+管理员\"测试\"");
        formulaArticle.setCategoryName("-后端\r\n架构");
        formulaArticle.setViewCount(88);
        formulaArticle.setStatus(1);
        formulaArticle.setCreateTime(Date.from(Instant.parse("2026-12-21T02:30:45Z")));

        Article leadingSpaceFormula = new Article();
        leadingSpaceFormula.setId(11);
        leadingSpaceFormula.setTitle("  @SUM(A1:A2)");
        leadingSpaceFormula.setAuthorName("fallback_user");
        leadingSpaceFormula.setCategoryName("\tSpringBoot");
        leadingSpaceFormula.setViewCount(null);
        leadingSpaceFormula.setStatus(0);
        leadingSpaceFormula.setCreateTime(null);

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        exportService.writeCsv(Arrays.asList(formulaArticle, leadingSpaceFormula), output);
        byte[] bytes = output.toByteArray();

        // 1. 验证 UTF-8 BOM 前导三字节
        assertTrue(bytes.length > 3);
        assertEquals((byte) 0xEF, bytes[0]);
        assertEquals((byte) 0xBB, bytes[1]);
        assertEquals((byte) 0xBF, bytes[2]);

        String csv = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        assertEquals(3, lines.length);
        assertEquals("ID,标题,作者,分类,浏览次数,状态,创建时间", lines[0]);

        // 2. 验证公式首字符前置单引号、双引号加倍转义、换行替换与东八区时间格式
        assertEquals(
                "10,\"'=CMD|' /C calc'!A0\",\"'+管理员\"\"测试\"\"\",\"'-后端 架构\",88,\"已发布\",\"2026-12-21 10:30:45\"",
                lines[1]
        );
        // 3. 验证前导空格 + @、制表符开头防护、作者名回退与空时间/草稿状态
        assertEquals(
                "11,\"'  @SUM(A1:A2)\",\"fallback_user\",\"'\tSpringBoot\",0,\"草稿\",\"\"",
                lines[2]
        );
    }

    @Test
    void writeExcelShouldProduceValidParseableXlsxWorkbookWithHeadersAndTypedCells() throws Exception {
        Article first = new Article();
        first.setId(1);
        first.setTitle("SpringBoot 与 MyBatis 实战");
        first.setAuthorNickname("曾润权");
        first.setCategoryName("JavaEE");
        first.setViewCount(126);
        first.setStatus(1);
        first.setCreateTime(Date.from(Instant.parse("2026-12-21T08:00:00Z")));

        Article second = new Article();
        second.setId(2);
        second.setTitle("=SUM(A1:A2) 公式文本安全测试");
        second.setAuthorName("writer_01");
        second.setCategoryName("随笔");
        second.setViewCount(5);
        second.setStatus(0);
        second.setCreateTime(null);

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        exportService.writeExcel(List.of(first, second), output);
        byte[] bytes = output.toByteArray();

        // OOXML .xlsx 文件本质为 ZIP 容器，前两字节应为 PK
        assertTrue(bytes.length > 100);
        assertEquals('P', (char) bytes[0]);
        assertEquals('K', (char) bytes[1]);

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = workbook.getSheet("文章列表");
            assertNotNull(sheet);
            assertEquals(2, sheet.getLastRowNum());

            Row header = sheet.getRow(0);
            assertEquals("ID", header.getCell(0).getStringCellValue());
            assertEquals("标题", header.getCell(1).getStringCellValue());
            assertEquals("作者", header.getCell(2).getStringCellValue());
            assertEquals("分类", header.getCell(3).getStringCellValue());
            assertEquals("浏览次数", header.getCell(4).getStringCellValue());
            assertEquals("状态", header.getCell(5).getStringCellValue());
            assertEquals("创建时间", header.getCell(6).getStringCellValue());

            Row row1 = sheet.getRow(1);
            assertEquals(CellType.NUMERIC, row1.getCell(0).getCellType());
            assertEquals(1.0, row1.getCell(0).getNumericCellValue());
            assertEquals("SpringBoot 与 MyBatis 实战", row1.getCell(1).getStringCellValue());
            assertEquals("曾润权", row1.getCell(2).getStringCellValue());
            assertEquals("JavaEE", row1.getCell(3).getStringCellValue());
            assertEquals(126.0, row1.getCell(4).getNumericCellValue());
            assertEquals("已发布", row1.getCell(5).getStringCellValue());
            assertEquals("2026-12-21 16:00:00", row1.getCell(6).getStringCellValue());

            Row row2 = sheet.getRow(2);
            // 含 = 前缀的标题在 Excel 中以纯 STRING 单元格存储，绝不作为公式单元格求值
            assertEquals(CellType.STRING, row2.getCell(1).getCellType());
            assertFalse(row2.getCell(1).getCellType() == CellType.FORMULA);
            assertEquals("=SUM(A1:A2) 公式文本安全测试", row2.getCell(1).getStringCellValue());
            assertEquals("writer_01", row2.getCell(2).getStringCellValue());
            assertEquals("草稿", row2.getCell(5).getStringCellValue());
            assertEquals("", row2.getCell(6).getStringCellValue());
        }
    }

    @Test
    void exportShouldHandleEmptyArticleListGracefully() throws Exception {
        ByteArrayOutputStream csvOut = new ByteArrayOutputStream();
        exportService.writeCsv(Collections.emptyList(), csvOut);
        String csvText = new String(csvOut.toByteArray(), 3, csvOut.size() - 3, StandardCharsets.UTF_8);
        assertEquals("ID,标题,作者,分类,浏览次数,状态,创建时间\r\n", csvText);

        ByteArrayOutputStream excelOut = new ByteArrayOutputStream();
        exportService.writeExcel(Collections.emptyList(), excelOut);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(excelOut.toByteArray()))) {
            assertEquals(0, workbook.getSheet("文章列表").getLastRowNum());
        }
    }
}
