package com.lcms.service;

import com.lcms.model.Account;
import com.lcms.repository.AccountRepository;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountImportServiceTest {

    private static final String[] HEADERS = {
            "抖音号", "手机号", "邮箱号", "验证码链接", "密码", "使用人",
            "青少年模式密码", "账号是否可用", "不可用原因", "不可用截图", "账号来源"
    };

    @Mock
    private AccountRepository repo;

    private AccountImportService service;

    @BeforeEach
    void setUp() {
        service = new AccountImportService(repo);
    }

    /** 按固定表头生成 xlsx 输入流 */
    private InputStream excel(String[][] rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet();
            Row head = sh.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) {
                head.createCell(i).setCellValue(HEADERS[i]);
            }
            for (int r = 0; r < rows.length; r++) {
                Row row = sh.createRow(r + 1);
                for (int c = 0; c < rows[r].length; c++) {
                    if (rows[r][c] != null) {
                        row.createCell(c).setCellValue(rows[r][c]);
                    }
                }
            }
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    /** 完全无行的空表 */
    private InputStream emptySheet() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.createSheet();
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    private String join(List<?> errors) {
        return String.join("\n", errors.stream().map(String::valueOf).toList());
    }

    @Test
    void emptySheetReturnsError() throws Exception {
        Map<String, Object> r = service.importExcel(emptySheet());
        assertThat(r.get("imported")).isEqualTo(0);
        assertThat(r.get("errors")).isEqualTo(List.of("表格为空"));
        verify(repo, never()).insert(any());
    }

    @Test
    void validRowsAreImported() throws Exception {
        String[][] rows = {
                {"d1", "13800138000", "a@b.com", null, "p1", null, null, null, null, null, "来源A"},
                {"d2", null, "c@d.com", "https://v", null, null, null, null, null, null, "来源B"},
        };
        when(repo.findAll(null)).thenReturn(List.of());
        Map<String, Object> r = service.importExcel(excel(rows));
        assertThat(r.get("imported")).isEqualTo(2);
        assertThat(r.get("skipped")).isEqualTo(0);
        assertThat((List<?>) r.get("errors")).isEmpty();
        verify(repo, times(2)).insert(any(Account.class));
    }

    @Test
    void emptyRowsAreSkipped() throws Exception {
        String[][] rows = {
                {"d1", "13800138000", "a@b.com", null, null, null, null, null, null, null, "来源A"},
                {null, null, null, null, null, null, null, null, null, null, null},
        };
        when(repo.findAll(null)).thenReturn(List.of());
        Map<String, Object> r = service.importExcel(excel(rows));
        assertThat(r.get("imported")).isEqualTo(1);
        assertThat(r.get("skipped")).isEqualTo(1);
        verify(repo, times(1)).insert(any(Account.class));
    }

    @Test
    void requireAtLeastTwoKeyFields() throws Exception {
        String[][] rows = {{"d1", null, null, null, null, null, null, null, null, null, "来源A"}};
        when(repo.findAll(null)).thenReturn(List.of());
        Map<String, Object> r = service.importExcel(excel(rows));
        assertThat(r.get("imported")).isEqualTo(0);
        assertThat(join((List<?>) r.get("errors"))).contains("至少需要 2 个字段有值");
        verify(repo, never()).insert(any());
    }

    @Test
    void emailMustContainAt() throws Exception {
        String[][] rows = {{"d1", "13800138000", "bad-email", null, null, null, null, null, null, null, "来源A"}};
        when(repo.findAll(null)).thenReturn(List.of());
        Map<String, Object> r = service.importExcel(excel(rows));
        assertThat(join((List<?>) r.get("errors"))).contains("邮箱号必须包含 @");
    }

    @Test
    void accountSourceRequired() throws Exception {
        String[][] rows = {{"d1", "13800138000", "a@b.com", null, null, null, null, null, null, null, null}};
        when(repo.findAll(null)).thenReturn(List.of());
        Map<String, Object> r = service.importExcel(excel(rows));
        assertThat(join((List<?>) r.get("errors"))).contains("账号来源必须填写");
    }

    @Test
    void duplicateDouyinWithinFile() throws Exception {
        String[][] rows = {
                {"d1", "13800138000", "a@b.com", null, null, null, null, null, null, null, "来源A"},
                {"d1", "13900139000", "c@d.com", null, null, null, null, null, null, null, "来源A"},
        };
        when(repo.findAll(null)).thenReturn(List.of());
        Map<String, Object> r = service.importExcel(excel(rows));
        assertThat(join((List<?>) r.get("errors"))).contains("抖音号「d1」与第 2 行重复");
        verify(repo, never()).insert(any());
    }

    @Test
    void duplicateInDatabase() throws Exception {
        Account existing = new Account();
        existing.setDouyinNo("d1");
        when(repo.findAll(null)).thenReturn(List.of(existing));
        String[][] rows = {{"d1", "13800138000", "a@b.com", null, null, null, null, null, null, null, "来源A"}};
        Map<String, Object> r = service.importExcel(excel(rows));
        assertThat(join((List<?>) r.get("errors"))).contains("已存在于数据库中");
        verify(repo, never()).insert(any());
    }

    @Test
    void atomicityAnyErrorMeansNoInsert() throws Exception {
        String[][] rows = {
                {"d1", "13800138000", "a@b.com", null, null, null, null, null, null, null, "来源A"},
                {"d2", "13900139000", "c@d.com", null, null, null, null, null, null, null, null}, // 缺来源
        };
        when(repo.findAll(null)).thenReturn(List.of());
        Map<String, Object> r = service.importExcel(excel(rows));
        assertThat(r.get("imported")).isEqualTo(0);
        assertThat((List<?>) r.get("errors")).isNotEmpty();
        verify(repo, never()).insert(any());
    }

    @Test
    void numericCellKeepsFullPrecision() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet();
            Row head = sh.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) {
                head.createCell(i).setCellValue(HEADERS[i]);
            }
            Row row = sh.createRow(1);
            row.createCell(0).setCellValue("d1");
            row.createCell(1).setCellValue(13800138000.0); // 数值单元格，不应出现科学计数法
            row.createCell(2).setCellValue("a@b.com");
            row.createCell(10).setCellValue("来源A");
            wb.write(out);

            when(repo.findAll(null)).thenReturn(List.of());
            Map<String, Object> r = service.importExcel(new ByteArrayInputStream(out.toByteArray()));
            assertThat(r.get("imported")).isEqualTo(1);
            ArgumentCaptor<Account> cap = ArgumentCaptor.forClass(Account.class);
            verify(repo).insert(cap.capture());
            assertThat(cap.getValue().getPhone()).isEqualTo("13800138000");
        }
    }

    @Test
    void headerMappingIgnoresColumnOrder() throws Exception {
        String[] shuffled = {"账号来源", "抖音号", "邮箱号", "手机号"};
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet();
            Row head = sh.createRow(0);
            for (int i = 0; i < shuffled.length; i++) {
                head.createCell(i).setCellValue(shuffled[i]);
            }
            Row row = sh.createRow(1);
            row.createCell(0).setCellValue("来源A");
            row.createCell(1).setCellValue("d1");
            row.createCell(2).setCellValue("a@b.com");
            row.createCell(3).setCellValue("13800138000");
            wb.write(out);

            when(repo.findAll(null)).thenReturn(List.of());
            Map<String, Object> r = service.importExcel(new ByteArrayInputStream(out.toByteArray()));
            assertThat(r.get("imported")).isEqualTo(1);
            ArgumentCaptor<Account> cap = ArgumentCaptor.forClass(Account.class);
            verify(repo).insert(cap.capture());
            Account a = cap.getValue();
            assertThat(a.getAccountSource()).isEqualTo("来源A");
            assertThat(a.getDouyinNo()).isEqualTo("d1");
            assertThat(a.getEmail()).isEqualTo("a@b.com");
            assertThat(a.getPhone()).isEqualTo("13800138000");
        }
    }
}
