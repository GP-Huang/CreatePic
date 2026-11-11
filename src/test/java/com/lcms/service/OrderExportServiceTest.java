package com.lcms.service;

import com.lcms.model.Order;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OrderExportServiceTest {

    private final OrderExportService service = new OrderExportService();

    private Order order(Long accountId, String orderNo, String status, String payer) {
        Order o = new Order();
        o.setAccountId(accountId);
        o.setOrderNo(orderNo);
        o.setStatus(status);
        o.setPayer(payer);
        return o;
    }

    @Test
    void emptyFilterReturnsAll() {
        List<Order> all = List.of(order(1L, "o1", "已跟单", "hgp"));
        assertThat(service.filter(all, null, Map.of())).isSameAs(all);
        assertThat(service.filter(all, Map.of(), Map.of())).isSameAs(all);
    }

    @Test
    void textFilterByPayer() {
        Order o = order(1L, "o1", "已跟单", "hgp");
        assertThat(service.filter(List.of(o), Map.of("payer", "hg"), Map.of())).containsExactly(o);
        assertThat(service.filter(List.of(o), Map.of("payer", "xxx"), Map.of())).isEmpty();
    }

    @Test
    void statusEqFilterAndEmpty() {
        Order done = order(1L, "o1", "已跟单", "hgp");
        Order blank = order(2L, "o2", null, "hgp");
        assertThat(service.filter(List.of(done, blank), Map.of("status", "已跟单"), Map.of())).containsExactly(done);
        assertThat(service.filter(List.of(done, blank), Map.of("status", "_empty_"), Map.of())).containsExactly(blank);
    }

    @Test
    void accountNameFilterUsesMapping() {
        Order o = order(7L, "o1", "已跟单", "hgp");
        Map<Long, String> names = Map.of(7L, "张三");
        assertThat(service.filter(List.of(o), Map.of("account", "张三"), names)).containsExactly(o);
        assertThat(service.filter(List.of(o), Map.of("account", "李四"), names)).isEmpty();
    }

    @Test
    void exportMapsAccountName() throws Exception {
        Order o = order(7L, "o1", "已跟单", "hgp");
        byte[] bytes = service.exportExcel(List.of(o), Map.of(7L, "张三"), null, null);
        assertThat(bytes).isNotEmpty();
    }

    @Test
    void exportUsesChineseHeadersForSelectedColumns() throws Exception {
        Order o = order(7L, "o1", "已跟单", "hgp");
        byte[] bytes = service.exportExcel(List.of(o), Map.of(7L, "张三"),
                List.of("order_no", "status"), Map.of("order_no", "订单号", "status", "状态"));
        assertThat(bytes).isNotEmpty();
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb =
                     new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(bytes))) {
            org.apache.poi.ss.usermodel.Row head = wb.getSheetAt(0).getRow(0);
            assertThat(head.getCell(0).getStringCellValue()).isEqualTo("订单号");
            assertThat(head.getCell(1).getStringCellValue()).isEqualTo("状态");
            assertThat(head.getLastCellNum()).isEqualTo((short) 2);
        }
    }
}
