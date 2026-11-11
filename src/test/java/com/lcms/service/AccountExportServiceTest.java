package com.lcms.service;

import com.lcms.model.Account;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AccountExportServiceTest {

    private final AccountExportService service = new AccountExportService();

    private Account acc(String douyinNo, String available, String unavailableImage) {
        Account a = new Account();
        a.setDouyinNo(douyinNo);
        a.setAvailable(available);
        a.setUnavailableImage(unavailableImage);
        return a;
    }

    @Test
    void emptyFilterReturnsAll() {
        List<Account> all = List.of(acc("d1", "1", "x"), acc("d2", "0", null));
        assertThat(service.filter(all, null)).isSameAs(all);
        assertThat(service.filter(all, Map.of())).isSameAs(all);
    }

    @Test
    void textFilterIsCaseInsensitiveContains() {
        Account a = acc("AbcDef", "1", null);
        List<Account> all = List.of(a);
        assertThat(service.filter(all, Map.of("douyinNo", "bcd"))).containsExactly(a);
        assertThat(service.filter(all, Map.of("douyinNo", "zzz"))).isEmpty();
    }

    @Test
    void availableEmptyFilter() {
        Account blank = acc("d1", null, null);
        Account filled = acc("d2", "1", null);
        assertThat(service.filter(List.of(blank, filled), Map.of("available", "_empty_"))).containsExactly(blank);
        assertThat(service.filter(List.of(blank, filled), Map.of("available", "1"))).containsExactly(filled);
    }

    @Test
    void imageHasOrNotFilter() {
        Account withImg = acc("d1", "1", "img.png");
        Account noImg = acc("d2", "1", null);
        assertThat(service.filter(List.of(withImg, noImg), Map.of("unavailableImage", "有"))).containsExactly(withImg);
        assertThat(service.filter(List.of(withImg, noImg), Map.of("unavailableImage", "无"))).containsExactly(noImg);
    }

    @Test
    void exportWritesBytes() throws Exception {
        Account a = acc("d1", "1", "img.png");
        a.setPhone("13800138000");
        assertThat(service.exportExcel(List.of(a), null, null)).isNotEmpty();
    }

    /** 指定字段导出：只写选中的列，表头用中文映射 */
    @Test
    void exportWithSelectedColumnsUsesChineseHeaders() throws Exception {
        Account a = acc("d1", "1", null);
        a.setPhone("13800138000");
        Map<String, String> labels = Map.of("douyin_no", "抖音号", "phone", "手机号");
        byte[] bytes = service.exportExcel(List.of(a), List.of("douyin_no", "phone"), labels);
        assertThat(bytes).isNotEmpty();

        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb =
                     new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(bytes))) {
            org.apache.poi.ss.usermodel.Sheet sh = wb.getSheetAt(0);
            org.apache.poi.ss.usermodel.Row head = sh.getRow(0);
            assertThat(head.getLastCellNum()).isEqualTo((short) 2);
            assertThat(head.getCell(0).getStringCellValue()).isEqualTo("抖音号");
            assertThat(head.getCell(1).getStringCellValue()).isEqualTo("手机号");
            assertThat(sh.getRow(1).getCell(0).getStringCellValue()).isEqualTo("d1");
            assertThat(sh.getRow(1).getCell(1).getStringCellValue()).isEqualTo("13800138000");
        }
    }

    /** 不传 columns 时按默认列全量导出（含 id / 账号编号 / 登陆方式） */
    @Test
    void exportWithoutColumnsFallsBackToDefaultColumns() throws Exception {
        Account a = acc("d1", "1", null);
        a.setId(9L);
        a.setAccountNo("A9");
        a.setLoginMethod("手机号");
        byte[] bytes = service.exportExcel(List.of(a), null, null);
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb =
                     new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(bytes))) {
            org.apache.poi.ss.usermodel.Sheet sh = wb.getSheetAt(0);
            org.apache.poi.ss.usermodel.Row head = sh.getRow(0);
            assertThat(head.getLastCellNum()).isEqualTo((short) 16);
            assertThat(head.getCell(0).getStringCellValue()).isEqualTo("id");   // 无映射时回退字段名
            assertThat(sh.getRow(1).getCell(0).getStringCellValue()).isEqualTo("9");
            assertThat(sh.getRow(1).getCell(1).getStringCellValue()).isEqualTo("A9");
        }
    }
}
