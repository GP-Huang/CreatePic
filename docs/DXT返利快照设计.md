# DXT 返利快照（选品库历史数据）

> 目的：DXT 选品库只有「当前时点」报价，平台不留历史。本模块每天全量快照一次，攒出品牌/商品返利率的历史，用于判断涨跌、辅助选品。
> 代码位置：`src/main/java/com/rebate/dxt/`（**独立模块**，只处理 DXT 平台数据，不涉及 FSG/ZDS）。

---

## 1. 上游数据源

`GET /catalog/items?current=&size=&sort=commission`（走 `DxtClient.searchItems`）

| 实测事实 | 值 |
|---|---|
| 全库商品数 | 约 **5580** 条（每天变化） |
| 品牌数（`/catalog/brands`） | **824** 个 / 11 个分类 |
| **单页上限** | **50** 条（传 `size=100` 也只回 50） |
| 全量请求数 | 约 **112 次/天**，间隔 250ms ≈ 30 秒 |

返回字段（逐条）：`id, shopName, itemName, brandId, brandName, categoryId, categoryName, commissionRate, subsidyRate, shareLink, coverUrl, expireTime[数组], favorite`

> 平台**没有**品牌返利历史/趋势接口（全站 198 个接口路径中无相关项）。平台侧能查的历史只有自己的成交/结算：`/orders/query/summary?beginDate=&endDate=`、`/orders/query/list?beginDate=&endDate=`、`/orders/query/export`。

---

## 2. 表结构（4 张，启动时自动建）

### 2.1 `dxt_item_snapshot`（商品日快照，全量）

唯一键 `(stat_date, item_id)`。

| 字段 | 类型 | 说明 |
|---|---|---|
| `stat_date` | TEXT | 采集日 `yyyy-MM-dd` |
| `captured_at` | TEXT | 采集时刻 |
| `item_id` | TEXT | 上游商品 id |
| `shop_name` / `item_name` | TEXT | 店铺 / 商品名 |
| `brand_id` / `brand_name` | TEXT | 品牌 |
| `category_id` / `category_name` | TEXT | 分类 |
| `commission_rate` | REAL | **返利率**（百分数，44 = 44%） |
| `subsidy_rate` | REAL | 补贴率 |
| `share_link` | TEXT | 转链口令（`weixin://dl/business/?t=...`） |
| `cover_url` | TEXT | 商品图 |
| `expire_time` | TEXT | 口令失效时间 `yyyy-MM-dd HH:mm` |
| `favorite` | INTEGER | 上游收藏标记 |
| `rank_no` | INTEGER | 当日按 `commission_rate` 倒序的名次（1 = 最高） |

索引：`(stat_date, rank_no)`、`(item_id, stat_date)`、`(brand_id, stat_date)`

### 2.2 `dxt_brand_snapshot`（品牌日聚合，涨跌分析主表）

唯一键 `(stat_date, brand_id)`。

| 字段 | 说明 |
|---|---|
| `brand_id` / `brand_name` / `category_id` / `category_name` | 品牌归属 |
| `item_count` | 当日该品牌商品数 |
| `rated_count` | 其中 `commission_rate > 0` 的数量 |
| `max_rate` / `min_rate` / `avg_rate` / `median_rate` | 返利率最高 / 最低 / 均值 / 中位数（**只统计 >0 的商品**，避免 0 返利拉低均值） |
| `max_subsidy` / `avg_subsidy` | 补贴率 |
| `top_item_id` / `top_item_name` / `top_rate` | 当日该品牌返利最高的商品 |

索引：`(stat_date, max_rate)`、`(brand_id, stat_date)`

### 2.3 `dxt_category_snapshot`（分类日聚合，大盘）

唯一键 `(stat_date, category_id)`：`item_count`、`brand_count`、`max_rate`、`avg_rate`、`median_rate`、`top_item_id/top_item_name/top_rate`。

### 2.4 `dxt_snapshot_log`（抓取日志）
唯一键 `stat_date`（同日重跑覆盖）：`started_at`、`finished_at`、`page_count`、`item_count`、`brand_count`、`category_count`、`total_reported`（上游 total）、`user_commission_factor` / `user_subsidy_factor`（账号佣金/补贴系数，等级变化时会整体跳变，用于解释数据突变）、`elapsed_ms`、`status`(`ok`/`fail`)、`message`。

> `status='ok'` 且 `item_count < total_reported` 时 `message` 会写明差多少，便于发现抓取不完整。

### 2.5 `dxt_shop_brand_map`（我的店铺 → 真实品牌）

`shop` 表里的 `brand` 是人工编辑的（可能对不上），但 `shopName` 能和快照里的 `shop_name` 对上。
唯一键 `shop_id`（每次快照后整表重建）。

| 字段 | 说明 |
|---|---|
| `stat_date` | 重建时的快照日 |
| `shop_id` / `shop_name` | 来自 `shop` 表（`market='dxt'`） |
| `brand_id` / `brand_name` | 快照里匹配出的真实品牌 |
| `manual_brand` | `shop` 表里人工填的品牌（`logo` 字段） |
| `brand_agree` | 人工品牌与上游品牌的**字面**包含关系（`1` 互相包含 / `0` 字面不同 / `NULL` 人工未填）。**仅作参考，不代表谁错**（`柏瑞美` vs `PRAMY`、`宝玑米` vs `PULJIM` 也会是 `0`） |
| `brand_item_count` | 该品牌在该店铺下的商品数 |
| `match_total` | 该店铺在快照里所有商品的合计数 |
| `match_ratio` | `brand_item_count / match_total`（越接近 1 越可信） |
| `updated_at` | 重建时间 |

**匹配规则**（逐级放宽）：

1. 店铺名归一化（去空白、去末尾“直播间”）后**完全相同**
2. 仍无 → **双向包含**（`快照名 contains 店铺名` 或反之）
3. 一个店铺命中多条快照记录 → 按 `brand_id` **汇总商品数**，取商品数**最多**的品牌（防同名店铺串品牌）

例：`shop.shopName = 柏瑞美官方旗舰店` ↔ 快照 `柏瑞美官方旗舰店直播间` → 品牌“柏瑞美”。
> **实测（2026-10-27，全量 5586 条）**：本地 108 个 dxt 店铺 → **105 个精确命中（97%）**，3 个未命中（`胡涂涂（方里专场）直播间`、`录迸甜心直播间`、`珀莱雅面膜官方直播间直播间`——快照里确无对应店铺，可能已下架/改名）。

> **⚠ 别拿“品牌名是否出现在店铺名里”判断商品品牌对不对**：选品库里的店铺多是**达人直播间**，直播间名与商品品牌本身就没有对应关系（例：`怡元坊食品专卖店` 带的品是 `盖中盖` 钙片、`ABC 甜睡裤官方` 的品牌名就叫 `卫生巾`）。上游 `brandId/brandName` 是**商品品牌**，可信；`brand_agree` 仅为字面比对结果。
---

## 3. 采集流程

```
① token = DxtAuthService.currentToken()；无 token → 记 fail 日志后返回
② GET /auth/getUserInfo → 记录 commissionRate / subsidyRate 系数
③ 分页抓 /catalog/items（sort=commission，size=50）：
     records 为空 or 不足 50 or 累计 ≥ total → 停止；每页 sleep 250ms
     安全上限 400 页
④ 内存排序（返利率倒序，相同按 item_id）→ 生成 rank_no
⑤ 聚合品牌 / 分类
⑥ 单事务写入：DELETE 当天三张表 → batch INSERT
⑦ 写 dxt_snapshot_log
```

- **幂等**：同一天重跑 = 先删当天再插，不会重复
- 抓取中途异常：已抓到的照写，日志 `status=fail`（便于发现当天数据不全）；一条都没抓到则只写日志
- **只读上游**，不做任何提交/认领动作

---

## 4. 定时与接口

| 触发 | 说明 |
|---|---|
| `DxtSnapshotScheduler` `cron = "0 0 4 * * *"` | 每天 04:00 自动抓一次 |
| `POST /api/rebate/dxt/snapshot?password=` | 手动触发，密码复用 `lcms.sql-password`（环境变量 `LCMS_SQL_PASSWORD`，无默认值），约 30 秒 |

查询接口（`date` 不传则取最新有数据的日期）：

| 接口 | 说明 |
|---|---|
| `GET /api/rebate/dxt/dates?limit=30` | 有快照的日期 |
| `GET /api/rebate/dxt/brands?date=&limit=50` | 某天品牌榜（按 `max_rate` 倒序） |
| `GET /api/rebate/dxt/categories?date=` | 某天分类大盘 |
| `GET /api/rebate/dxt/brand/history?brandId=&limit=90` | 品牌历史（倒序，绘图自行反转） |
| `GET /api/rebate/dxt/items?date=&brandId=&limit=100` | 商品明细（按返利率倒序） |
| `GET /api/rebate/dxt/logs?limit=10` | 抓取日志 |
| `GET /api/rebate/dxt/overview` | 大盘概览（商品/品牌/店铺覆盖、均值最高、补贴商品、分类、日志） |
| `GET /api/rebate/dxt/my-shops?date=` | **我的店铺视角**（店铺 → 品牌 → 今日返利 + 与上一快照日对比） |
| `GET /api/rebate/dxt/unmatched` | 对不上快照的店铺（需人工检查改名/下架） |
| `GET /api/rebate/dxt/changes?date=&limit=20` | 变动榜（品牌 `max_rate` 变动 + 商品 `commission_rate` 变动） |
| `POST /api/rebate/dxt/map/rebuild?password=&date=` | 只重建店铺→品牌映射（不重抓上游） |

## 4.1 页面

`/lcms/rebate.html`（导航「📈 返利」）：

- 顶部：快照日选择 + 手动抓取 + 重建映射；卡片显示商品数/品牌数/**我的店铺已对上数**/均值/最高/有补贴商品；最近一次抓取状态与账号系数
- **我的店铺**：店铺 | 品牌（匹配率）| 品牌商品数 | 最高/均值返利 | 与上一快照日变动 | Top 商品 + 「趋势」按钮
- **变动榜**：品牌榜 + 商品榜（今日 vs 上一个快照日，按变动绝对值倒序）
- **分类大盘**：11 个分类的商品数/品牌数/最高/均值/中位
- **品牌详情弹窗**：`max_rate` 折线图（canvas）+ 当日 Top 商品（可一键复制口令）

---

## 5. 数据量与保留

| 表 | 每天 | 3 个月 |
|---|---|---|
| `dxt_item_snapshot` | ≈ 5580 行 | ≈ 50 万行（约 200 MB） |
| `dxt_brand_snapshot` | ≈ 824 行 | ≈ 7.4 万行 |
| `dxt_category_snapshot` | 11 行 | 990 行 |

- **暂不做自动清理**（90 天是很久以后的事，需要时再加）
- SQLite 50 万行无压力；查询必须带 `stat_date` 范围
- 定期 `VACUUM` 可回收删除后的空间（当前不删数据，暂不需要）

---

## 6. 常用分析 SQL

```sql
-- 品牌涨幅榜（今日 max_rate vs 近 7 日均值）
WITH t AS (
  SELECT brand_id, brand_name, max_rate FROM dxt_brand_snapshot
  WHERE stat_date = (SELECT MAX(stat_date) FROM dxt_brand_snapshot)
), b AS (
  SELECT brand_id, AVG(max_rate) AS avg7 FROM dxt_brand_snapshot
  WHERE stat_date >= date('now','localtime','-8 days')
    AND stat_date < (SELECT MAX(stat_date) FROM dxt_brand_snapshot)
  GROUP BY brand_id
)
SELECT t.brand_name, t.max_rate AS 今日, ROUND(b.avg7, 2) AS 近7日均, ROUND(t.max_rate - b.avg7, 2) AS 变动
FROM t JOIN b USING (brand_id)
WHERE t.max_rate > 0 AND b.avg7 > 0
ORDER BY 变动 DESC LIMIT 20;

-- 某品牌 30 天曲线
SELECT stat_date, max_rate, avg_rate, median_rate FROM dxt_brand_snapshot
WHERE brand_id = '37717' ORDER BY stat_date DESC LIMIT 30;

-- 商品单日异动（今天 vs 昨天）
SELECT t.item_name, t.commission_rate AS 今日, y.commission_rate AS 昨日,
       ROUND(t.commission_rate - y.commission_rate, 2) AS 变动
FROM dxt_item_snapshot t
JOIN dxt_item_snapshot y ON y.item_id = t.item_id
WHERE t.stat_date = date('now','localtime')
  AND y.stat_date = date('now','localtime','-1 day')
ORDER BY 变动 DESC LIMIT 20;
```

> 返利率是百分数，**不要直接 `SUM`**；算整体返利率要用金额加权。
