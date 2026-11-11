package com.lcms.service;

import com.lcms.model.Order;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 订单导出 + 服务端筛选（与前端筛选逻辑保持一致）。
 * 导出当前筛选条件下的订单为 xlsx；导出的列由前端勾选，表头用中文映射。
 */
@Service
public class OrderExportService {

    /** 默认导出列（未指定字段时使用；口径与旧版一致） */
    private static final List<String> DEFAULT_COLUMNS = List.of(
            "account_id", "order_no", "status", "follow_system", "product", "express_no", "express_address",
            "address_changed", "address_change_result", "no_change_address_reason", "picked_up", "arrived",
            "express_status", "follower", "payer", "rebate_amount", "rebate_rate", "order_time");

    /**
     * 按指定字段导出。
     * 注意翻译列：`account_id` 导出**账号名**（抖音号/使用人），`status` 导出**状态名**，`is_refunded` 导出 是/否。
     */
    public byte[] exportExcel(List<Order> orders, Map<Long, String> accountNames,
                              List<String> columns, Map<String, String> labels) throws Exception {
        List<String> cols = (columns == null || columns.isEmpty()) ? DEFAULT_COLUMNS : columns;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("订单");
            Row head = sh.createRow(0);
            for (int i = 0; i < cols.size(); i++) {
                String label = labels == null ? null : labels.get(cols.get(i));
                head.createCell(i).setCellValue(label == null || label.isBlank() ? cols.get(i) : label);
            }
            int r = 1;
            for (Order o : orders) {
                Row row = sh.createRow(r++);
                for (int i = 0; i < cols.size(); i++) {
                    String v = valueOf(o, cols.get(i), accountNames);
                    if (v != null) {
                        row.createCell(i).setCellValue(v);
                    }
                }
            }
            for (int i = 0; i < cols.size(); i++) {
                sh.setColumnWidth(i, 16 * 256);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    /** 字段 → 单元格值 */
    private static String valueOf(Order o, String col, Map<Long, String> accountNames) {
        switch (col) {
            case "id":
                return o.getId() == null ? null : String.valueOf(o.getId());
            case "account_id":
                if (o.getAccountId() == null) {
                    return "";
                }
                return accountNames == null ? "#" + o.getAccountId()
                        : accountNames.getOrDefault(o.getAccountId(), "#" + o.getAccountId());
            case "order_no":
                return o.getOrderNo();
            case "status":
                return o.getStatus();
            case "follow_system":
                return o.getFollowSystem();
            case "product":
                return o.getProduct();
            case "express_no":
                return o.getExpressNo();
            case "express_time":
                return o.getExpressTime();
            case "express_address":
                return o.getExpressAddress();
            case "no_express_reason":
                return o.getNoExpressReason();
            case "no_express_time":
                return o.getNoExpressTime();
            case "address_changed":
                return o.getAddressChanged();
            case "address_change_result":
                return o.getAddressChangeResult();
            case "no_change_address_reason":
                return o.getNoChangeAddressReason();
            case "picked_up":
                return o.getPickedUp();
            case "express_status":
                return o.getExpressStatus();
            case "arrived":
                return o.getArrived();
            case "pickup_code":
                return o.getPickupCode();
            case "arrived_remark":
                return o.getArrivedRemark();
            case "arrived_image":
                return o.getArrivedImage();
            case "arrived_check_time":
                return o.getArrivedCheckTime();
            case "follower":
                return o.getFollower();
            case "order_time":
                return o.getOrderTime();
            case "payer":
                return o.getPayer();
            case "pay_amount":
                return o.getPayAmount();
            case "rebate_amount":
                return o.getRebateAmount();
            case "rebate_rate":
                return o.getRebateRate();
            case "scan_express_no":
                return o.getScanExpressNo();
            case "scan_express_no_time":
                return o.getScanExpressNoTime();
            case "scan_image":
                return o.getScanImage();
            case "is_refunded":
                if (o.getIsRefunded() == null) {
                    return "";
                }
                return o.getIsRefunded() == 1 ? "是" : "否";
            case "order_address":
                return o.getOrderAddress();
            default:
                return null;
        }
    }

    /** 按筛选条件过滤（字段名与前端 COLS key 一致；account 列按账号名匹配） */
    public List<Order> filter(List<Order> all, Map<String, String> f, Map<Long, String> accountNames) {
        if (f == null || f.isEmpty()) {
            return all;
        }
        List<Order> result = new ArrayList<>();
        for (Order o : all) {
            if (matches(o, f, accountNames)) {
                result.add(o);
            }
        }
        return result;
    }

    private boolean matches(Order o, Map<String, String> f, Map<Long, String> accountNames) {
        return textMatch(accountNames.getOrDefault(o.getAccountId(), ""), f.get("account"))
                && textMatch(o.getOrderNo(), f.get("orderNo"))
                && textMatch(o.getFollowSystem(), f.get("followSystem"))
                && textMatch(o.getProduct(), f.get("product"))
                && textMatch(o.getExpressNo(), f.get("expressNo"))
                && textMatch(o.getScanExpressNoTime(), f.get("scanExpressNoTime"))
                && textMatch(o.getExpressAddress(), f.get("expressAddress"))
                && textMatch(o.getNoChangeAddressReason(), f.get("noChangeAddressReason"))
                && textMatch(o.getAddressChangeResult(), f.get("addressChangeResult"))
                && textMatch(o.getExpressStatus(), f.get("expressStatus"))
                && textMatch(o.getFollower(), f.get("follower"))
                && textMatch(o.getPayer(), f.get("payer"))
                && textMatch(o.getRebateAmount(), f.get("rebateAmount"))
                && textMatch(o.getRebateRate(), f.get("rebateRate"))
                && textMatch(o.getOrderTime(), f.get("orderTime"))
                && eqMatch(o.getStatus(), f.get("status"))
                && eqMatch(o.getAddressChanged(), f.get("addressChanged"))
                && eqMatch(o.getPickedUp(), f.get("pickedUp"))
                && eqMatch(o.getArrived(), f.get("arrived"));
    }

    private boolean textMatch(String val, String kw) {
        if (kw == null || kw.isBlank()) {
            return true;
        }
        return val != null && val.toLowerCase().contains(kw.toLowerCase());
    }

    private boolean eqMatch(String val, String kw) {
        if (kw == null || kw.isBlank()) {
            return true;
        }
        if ("_empty_".equals(kw)) {
            return val == null || val.isBlank();
        }
        return kw.equals(val);
    }
}
