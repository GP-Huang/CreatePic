package com.kuaidi;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 快递表「列自动识别」：上传后猜出哪列是快递单号、哪列是状态、哪列是扫码值。
 *
 * <p>打分思路（务实的启发式，不追求通用表格理解）：</p>
 * <ul>
 *   <li><b>表头关键词</b>最强：单号/运单/快递/物流/tracking → 单号列；状态/取件/签收 → 状态列；扫码/扫描/取件值 → 扫码列</li>
 *   <li><b>值形状</b>次之：{@code ^[A-Za-z]{0,4}\d{10,25}$} 命中率高 → 单号列；值集中在「已取件/已入库/是/否」→ 状态列</li>
 *   <li><b>扫码列</b>：默认全空，靠"表头关键词 → 与单号列有交集 → 紧邻状态列/单号列+2"的布局兜底</li>
 * </ul>
 *
 * <p>同时产出「体检提醒」：单号列里不像单号的、重复的、为空的行。</p>
 */
public final class KuaidiColumnDetector {

    /** 最多扫多少行做样本（够判断，也不想大表卡住） */
    private static final int SAMPLE_ROWS = 300;
    /** 每列最多保留多少个样本值 */
    private static final int MAX_SAMPLES = 120;
    /** 数据行里最多检查多少行做体检 */
    private static final int CHECK_ROWS = 2000;

    private static final Set<String> STATUS_WORDS = new LinkedHashSet<>(List.of(
            "已取件", "已入库", "已签收", "部分取件", "未取件", "待取件", "已出库", "是", "否", "y", "n", "done"));

    /** 单号列表头关键词（宽松：包含即算；按列从左到右「首个命中」优先） */
    private static final String[] CODE_KW = {
            "快递单", "快递号", "快递编号", "快递号码", "运单", "物流单", "物流编号", "物流号",
            "单号", "编号", "号码", "tracking", "waybill", "express", "track no"};
    /** 表头出现这些词就判为「不是快递单号列」（哪怕含「快递/单号」）：快递公司/快递费/快递状态/抖音订单号… */
    private static final String[] CODE_BLACK = {
            "公司", "快递费", "运费", "邮费", "状态", "备注", "快递员", "电话", "手机", "地址",
            "时间", "日期", "网点", "重量", "数量", "金额", "价格", "订单", "店铺", "商品",
            "平台", "收件人", "寄件人", "姓名", "省份", "城市"};
    private static final String[] STATUS_KW = {"状态", "取件", "签收", "是否", "入库"};
    private static final String[] SCAN_KW = {"扫码", "扫描", "取件值", "已扫", "实收"};

    private KuaidiColumnDetector() {
    }

    /** 识别结果（同时给前端做「确认卡片」展示） */
    public static final class Result {
        public String sheetName = "";
        public int headerRow = -1;
        public int dataStartRow = 0;
        public int codeCol = -1;
        public int statusCol = -1;
        public int scanCol = -1;
        public double confidence = 0;
        public List<Integer> codeCandidates = new ArrayList<>();
        public List<Integer> statusCandidates = new ArrayList<>();
        public List<Integer> scanCandidates = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
        /** 列索引（0 起）→ 表头文字（前端下拉显示「F · 快递单号」用） */
        public Map<Integer, String> headerText = new LinkedHashMap<>();
        /** 为什么选这一列（前端确认卡展示） */
        public String codeReason = "";
        /** 列索引（0 起）→ 最多 3 个示例值 */
        public Map<Integer, List<String>> samples = new LinkedHashMap<>();
        public int dataRows = 0;

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sheetName", sheetName);
            m.put("headerRow", headerRow);
            m.put("dataStartRow", dataStartRow);
            m.put("codeCol", codeCol);
            m.put("statusCol", statusCol);
            m.put("scanCol", scanCol);
            m.put("confidence", Math.round(confidence * 100) / 100.0);
            m.put("codeCandidates", codeCandidates);
            m.put("statusCandidates", statusCandidates);
            m.put("scanCandidates", scanCandidates);
            m.put("warnings", warnings);
            m.put("samples", samples);
            m.put("dataRows", dataRows);
            m.put("headerText", headerText);
            m.put("codeReason", codeReason);
            return m;
        }
    }

    public static Result detect(Sheet sheet) {
        Result r = new Result();
        if (sheet == null) {
            r.warnings.add("表格里没有可读的工作表");
            return r;
        }
        r.sheetName = sheet.getSheetName() == null ? "" : sheet.getSheetName();

        int first = sheet.getFirstRowNum();
        int last = sheet.getLastRowNum();
        if (last < first) {
            r.warnings.add("表格是空的");
            return r;
        }
        int scanLast = Math.min(last, first + SAMPLE_ROWS);

        // 1) 表头行：前 10 行里「第一个含单号类关键字的行」；都没有再回退启发式
        r.headerRow = findHeaderRow(sheet, first, Math.min(scanLast, first + 9));
        r.dataStartRow = r.headerRow >= 0 ? r.headerRow + 1 : first;

        // 2) 列数
        int maxCol = 0;
        for (int i = first; i <= scanLast; i++) {
            Row row = sheet.getRow(i);
            if (row != null && row.getLastCellNum() > maxCol) {
                maxCol = row.getLastCellNum();
            }
        }
        if (maxCol <= 0) {
            r.warnings.add("表格是空的");
            return r;
        }

        // 3) 每列样本（跳过表头行）+ 表头文本
        List<List<String>> samples = new ArrayList<>(maxCol);
        for (int c = 0; c < maxCol; c++) {
            samples.add(new ArrayList<>());
        }
        String[] headerText = new String[maxCol];
        if (r.headerRow >= 0) {
            Row hr = sheet.getRow(r.headerRow);
            for (int c = 0; c < maxCol; c++) {
                headerText[c] = hr == null ? "" : KuaidiScanService.cellString(hr.getCell(c)).trim();
                if (!headerText[c].isEmpty()) {
                    r.headerText.put(c, headerText[c]);
                }
            }
        }

        int dataRows = 0;
        for (int i = r.dataStartRow; i <= scanLast; i++) {
            Row row = sheet.getRow(i);
            if (row == null) {
                continue;
            }
            boolean any = false;
            for (int c = 0; c < maxCol; c++) {
                String v = KuaidiScanService.cellString(row.getCell(c));
                if (!v.isEmpty()) {
                    any = true;
                    if (samples.get(c).size() < MAX_SAMPLES) {
                        samples.get(c).add(v);
                    }
                }
            }
            if (any) {
                dataRows++;
            }
        }
        r.dataRows = dataRows;

        // 4) 打分
        double[] codeScore = new double[maxCol];
        double[] statusScore = new double[maxCol];
        boolean[] headerCode = new boolean[maxCol];
        boolean[] headerStatus = new boolean[maxCol];
        boolean[] headerScan = new boolean[maxCol];
        double[] ratio = new double[maxCol];

        for (int c = 0; c < maxCol; c++) {
            List<String> vs = samples.get(c);
            int n = vs.size();
            double fill = dataRows <= 0 ? 0 : (double) n / dataRows;
            long distinct = vs.stream().distinct().count();
            double uniq = n == 0 ? 0 : (double) distinct / n;
            long look = vs.stream().filter(KuaidiColumnDetector::looksLikeCode).count();
            double codeRatio = n == 0 ? 0 : (double) look / n;
            long st = vs.stream().filter(v -> STATUS_WORDS.contains(v.trim().toLowerCase(Locale.ROOT))).count();
            double statusRatio = n == 0 ? 0 : (double) st / n;

            String h = headerText[c] == null ? "" : headerText[c].toLowerCase(Locale.ROOT);
            boolean headerBlack = containsAny(h, CODE_BLACK);
            headerCode[c] = containsAny(h, CODE_KW) && !headerBlack;
            headerStatus[c] = containsAny(h, STATUS_KW);
            headerScan[c] = containsAny(h, SCAN_KW);
            ratio[c] = codeRatio;

            codeScore[c] = 0.55 * codeRatio + 0.20 * (headerCode[c] ? 1 : 0) + 0.15 * uniq + 0.10 * fill;
            if (headerBlack) {
                codeScore[c] -= 0.30;   // 「快递公司/快递状态/快递费」这类明确不是单号
            }
            statusScore[c] = 0.60 * statusRatio + 0.20 * (headerStatus[c] ? 1 : 0) + 0.20 * (distinct <= 5 ? 1 : 0);

            // 示例值（给前端下拉看）
            List<String> ex = new ArrayList<>();
            for (String v : vs) {
                if (ex.size() >= 3) {
                    break;
                }
                ex.add(v.length() > 24 ? v.substring(0, 24) + "…" : v);
            }
            if (!ex.isEmpty()) {
                r.samples.put(c, ex);
            }
        }

        // 5) 选列：表头「首个命中」优先（从左往右第一个写着「快递单号/运单号/单号…」的列就是它），
        //    表头都没命中才回退按值的格式打分
        int firstHeaderHit = -1;
        for (int c = 0; c < maxCol; c++) {
            if (headerCode[c]) {
                firstHeaderHit = c;
                break;
            }
        }
        r.codeCol = firstHeaderHit >= 0 ? firstHeaderHit : argmax(codeScore, -1, 0.35);
        r.statusCol = argmax(statusScore, r.codeCol, 0.30);

        if (r.codeCol < 0 && r.statusCol < 0) {
            r.warnings.add("没能识别出列结构，请手动指定");
            return r;
        }
        if (r.codeCol < 0) {
            r.codeCol = r.statusCol == 0 ? 1 : 0;
        }

        // 扫码列：先看表头关键词，再看与单号列的交集，最后按布局兜底
        Set<String> codeVals = new LinkedHashSet<>(samples.get(r.codeCol));
        double best = 0.30;
        for (int c = 0; c < maxCol; c++) {
            if (c == r.codeCol || c == r.statusCol) {
                continue;
            }
            List<String> vs = samples.get(c);
            double overlap = 0;
            if (!vs.isEmpty() && !codeVals.isEmpty()) {
                long hit = vs.stream().filter(codeVals::contains).count();
                overlap = (double) hit / vs.size();
            }
            double empty = dataRows <= 0 ? 1 : 1.0 - Math.min(1.0, (double) vs.size() / dataRows);
            double s = 0.50 * overlap + 0.25 * empty + (headerScan[c] ? 0.60 : 0);
            if (s > best) {
                best = s;
                r.scanCol = c;
            }
        }
        if (r.scanCol < 0) {
            for (int t : new int[]{r.statusCol + 1, r.codeCol + 2, r.codeCol + 1}) {
                if (t >= 0 && t < maxCol && t != r.codeCol && t != r.statusCol) {
                    r.scanCol = t;
                    break;
                }
            }
        }
        if (r.scanCol < 0) {
            for (int c = 0; c < maxCol; c++) {
                if (c != r.codeCol && c != r.statusCol) {
                    r.scanCol = c;
                    break;
                }
            }
        }

        // 6) 候选
        r.codeCandidates = topN(codeScore, 3, 0.30);
        r.statusCandidates = topN(statusScore, 3, 0.25);
        r.scanCandidates = new ArrayList<>(r.codeCandidates);

        // 7) 选择理由 + 置信度（前端确认卡显示「为什么选这列」）
        double codeBest = r.codeCol >= 0 ? codeScore[r.codeCol] : 0;
        double statusBest = r.statusCol >= 0 ? statusScore[r.statusCol] : 0;
        if (r.codeCol >= 0) {
            String hn = headerText[r.codeCol] == null ? "" : headerText[r.codeCol].trim();
            int pct = (int) Math.round(ratio[r.codeCol] * 100);
            if (headerCode[r.codeCol]) {
                r.codeReason = "表头「" + hn + "」含单号字样，从左往右第一个命中的就是它";
                if (pct < 50) {
                    r.codeReason += "（但只有 " + pct + "% 的值像单号格式，请核对）";
                    r.warnings.add("「" + KuaidiScanService.colName(r.codeCol) + " 列」表头写着单号，但只有 "
                            + pct + "% 的值像快递单号，确认下是不是选错列了");
                }
            } else {
                r.codeReason = "表头没有单号字样，按值的格式判断（" + pct + "% 的行像单号）";
            }
            double conf = headerCode[r.codeCol] ? 0.70 + 0.30 * ratio[r.codeCol]
                    : Math.min(1.0, (codeBest * 1.2 + statusBest * 0.8) / 1.6);
            r.confidence = Math.min(1.0, conf);
        } else {
            r.confidence = 0;
        }

        // 8) 体检
        checkColumns(sheet, maxCol, r);
        return r;
    }

    // ---------- 体检 ----------

    private static void checkColumns(Sheet sheet, int maxCol, Result r) {
        if (r.codeCol < 0 || r.codeCol >= maxCol) {
            return;
        }
        int badCount = 0;
        int badRow = -1;
        String badVal = "";
        int emptyRows = 0;
        int checked = 0;
        Map<String, Integer> seen = new LinkedHashMap<>();
        int dup = 0;
        int last = Math.min(sheet.getLastRowNum(), r.dataStartRow + CHECK_ROWS);
        for (int i = r.dataStartRow; i <= last; i++) {
            Row row = sheet.getRow(i);
            if (row == null) {
                continue;
            }
            checked++;
            String v = KuaidiScanService.cellString(row.getCell(r.codeCol)).trim();
            if (v.isEmpty()) {
                emptyRows++;
                continue;
            }
            if (!looksLikeCode(v)) {
                badCount++;
                if (badRow < 0) {
                    badRow = i + 1;
                    badVal = v.length() > 24 ? v.substring(0, 24) + "…" : v;
                }
            }
            if (seen.merge(v, 1, Integer::sum) == 2) {
                dup++;
            }
        }
        String colName = KuaidiScanService.colName(r.codeCol);
        if (badCount > 0) {
            r.warnings.add("「" + colName + " 列」有 " + badCount + " 行不像快递单号，例如第 " + badRow
                    + " 行『" + badVal + "』——这些行扫码时匹配不上，建议改成纯快递单号");
        }
        if (dup > 0) {
            r.warnings.add("「" + colName + " 列」有 " + dup + " 个重复单号");
        }
        if (emptyRows > 0) {
            r.warnings.add("「" + colName + " 列」有 " + emptyRows + " 行为空（这些行不计入总件数）");
        }
        if (checked == 0) {
            r.warnings.add("没有读到数据行，请确认表头下方有数据");
        }
    }

    // ---------- 工具 ----------

    /** 快递单号形态：可选 ≤4 位字母前缀 + 10~25 位数字；含中文/太短太长都不算 */
    public static boolean looksLikeCode(String raw) {
        if (raw == null) {
            return false;
        }
        String s = raw.trim();
        if (s.isEmpty() || s.length() > 40 || containsCjk(s)) {
            return false;
        }
        String compact = s.replaceAll("[\\s\\-]", "");
        return compact.matches("[A-Za-z]{0,4}\\d{10,25}");
    }

    /**
     * 表头行：优先「第一个含单号类关键词的行」（表头写在标题下方几行也能找到）；
     * 都没有关键词时才回退「非空文本 ≥2 且不含数字」的启发式。
     */
    private static int findHeaderRow(Sheet sheet, int from, int to) {
        int kwRow = -1;
        int textRow = -1;
        for (int r = from; r <= to; r++) {
            Row row = sheet.getRow(r);
            if (row == null) {
                continue;
            }
            int text = 0;
            int num = 0;
            int kw = 0;
            int nonEmpty = 0;
            short last = row.getLastCellNum();
            for (int c = 0; c < last; c++) {
                String v = KuaidiScanService.cellString(row.getCell(c)).trim();
                if (v.isEmpty()) {
                    continue;
                }
                nonEmpty++;
                if (v.matches(".*\\d.*")) {
                    num++;
                } else if (containsCjk(v)) {
                    text++;
                }
                String lv = v.toLowerCase(Locale.ROOT);
                if (containsAny(lv, CODE_KW) && !containsAny(lv, CODE_BLACK)) {
                    kw++;
                }
            }
            // 标题行（「快递入库明细表」这种只有一个单元格）不算表头，要求 ≥2 列有内容
            if (kw > 0 && num == 0 && nonEmpty >= 2 && kwRow < 0) {
                kwRow = r;
            }
            if (text >= 2 && num == 0 && textRow < 0) {
                textRow = r;
            }
            if (kwRow >= 0 && textRow >= 0) {
                break;
            }
        }
        return kwRow >= 0 ? kwRow : textRow;
    }

    private static int argmax(double[] arr, int exclude, double min) {
        int best = -1;
        double v = min;
        for (int i = 0; i < arr.length; i++) {
            if (i == exclude) {
                continue;
            }
            if (arr[i] > v) {
                v = arr[i];
                best = i;
            }
        }
        return best;
    }

    private static List<Integer> topN(double[] arr, int n, double min) {
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] >= min) {
                idx.add(i);
            }
        }
        idx.sort((a, b) -> Double.compare(arr[b], arr[a]));
        return idx.size() > n ? new ArrayList<>(idx.subList(0, n)) : idx;
    }

    private static boolean containsAny(String s, String[] kws) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (String kw : kws) {
            if (s.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsCjk(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4e00 && c <= 0x9fa5) {
                return true;
            }
        }
        return false;
    }
}
