# ZDS 接口文档（电商工作系统 · 好单库体系）

> 总入口：功能 / 页面 / 接口总览见 [`系统使用手册.md`](./系统使用手册.md)；AI 开发用 [`AI-开发速查.md`](./AI-开发速查.md)。改代码涉及流程/字段时必须同步更新文档。

> 本文档记录「ZDS」返利平台上游接口的逆向结果，供后端对接使用。
> 结构与 `DXT接口文档.md`、`FSG接口文档.md` 保持一致。

---

## 1. 基础信息

| 项 | 值 |
|---|---|
| API Base URL | `https://api.subsidy.product.fudai.life` |
| 前端域名 | `http://w5g5wr74gn.agent.product.1pha.cn`（子域 `w5g5wr74gn` 即 `from_uid`） |
| 协议 | HTTPS / JSON |
| 认证方式 | 请求头 `Authorization: Bearer <token>` |
| 登录接口 | `POST /login`（**无验证码**，表单直登） |
| token 存储 | `data/shangcheng/zds/session.json` |

### 1.1 统一响应结构

```json
{ "code": 200, "msg": "SUCCESS", "data": { } }
```

- `code`：`200` 成功；`1001` 未登录；其它为失败。
- 成功码是数字 `200`（与 FSG 相同，与 DXT 的字符串 `"0000"` 不同）。

### 1.2 登录（无验证码）

```
POST /login
Content-Type: application/x-www-form-urlencoded

username=13155870330&password=***&from_uid=w5g5wr74gn
```

- `from_uid`：代理子域标识（即前端域名的那段子域）。
- 成功返回 `{ code:200, data:{ token } }`。

---

## 2. 基础接口

| 接口 | 方法 | 说明 |
|---|---|---|
| `/login` | POST | 登录（form） |
| `/logout` | - | 退出 |
| `/user/getInfo` | GET | 用户信息（`id`、`username`、`nickname`、`commission_mode`、`distributor_link` 等） |
| `/user/chainTransferLog/index` | GET | 高佣产品库（`page`、`pageSize`、`order_field=2`、`product_id_or_name`） |
| `/user/order/orderRanking` | GET | 商品排行榜（`type=2`），返回 `data.items[]`，**无 `id` 字段** |

`/user/chainTransferLog/index` 返回 `data.items[]`，关键字段：

| 字段 | 含义 |
|---|---|
| `id` | 商品 ID（**稳定唯一键**，刷新口令时按它精确匹配） |
| `author_name` | 直播间名（店铺名，入库的 `shopName`） |
| `shop_name` | 品牌名（入库的 `brand`） |
| `title` | 商品标题（同名直播间下区分不同商品） |
| `ad_type` | `1`=普通店铺、`2`=直播间（后端只取 `2`） |
| `commission_split` | 佣金率 |
| `wechat_url` | 返利链接（口令） |
| `expire_time` | 口令失效时间 |

> `orderRanking` 返回的每条没有 `id`，字段含 `author_name`、`title`、`wechat_url`、`copyContent`、`commission_rate`、`order_num`、`price`、`commission` 等；后端已过滤 `copyContent` 含「店铺」的店铺类口令，并按 `author_name + wechat_url` 去重。

---

## 3. 报单记录（reportRecord）接口

### 3.1 报单记录汇总（重点，本次实测）

```
GET /user/reportRecord/summary
    ?trade_id=6918795656252369985
    &self_remark=&bind_status=&order_status=&risk_type=&order_type=&settle_status=
    &start_time=&end_time=
    &order_start_time=&order_end_time=
    &confirm_start_time=&confirm_end_time=
    &settle_start_time=&settle_end_time=
    &order_settle_start_time=&order_settle_end_time=
Authorization: Bearer <token>
```

**筛选参数**（均可空）：

| 参数 | 含义 |
|---|---|
| `trade_id` | 订单号 |
| `self_remark` | 自定义备注 |
| `bind_status` | 绑定状态 |
| `order_status` | 订单状态 |
| `risk_type` | 风险类型 |
| `order_type` | 订单类型 |
| `settle_status` | 结算状态 |
| `start_time` / `end_time` | 报单时间范围 |
| `order_start_time` / `order_end_time` | 下单时间范围 |
| `confirm_start_time` / `confirm_end_time` | 确认时间范围 |
| `settle_start_time` / `settle_end_time` | 结算时间范围 |
| `order_settle_start_time` / `order_settle_end_time` | 订单结算时间范围 |

**返回 `data` 字段**（汇总值）：

| 字段 | 含义 |
|---|---|
| `all_report_record_num` | 全部报单记录数 |
| `effective_report_record_num` | 有效报单记录数 |
| `all_pay_amount` | 全部支付金额（字符串） |
| `effective_pay_amount` | 有效支付金额 |
| `all_commission` | 全部佣金 |
| `settle_commission` | 已结算佣金 |
| `today_all_report_record_num` | 今日全部报单数 |
| `today_effective_report_record_num` | 今日有效报单数 |

#### 实测返回

```json
{ "msg": "SUCCESS", "code": 200,
  "data": {
    "all_report_record_num": 1,
    "effective_report_record_num": 1,
    "all_pay_amount": "50.90",
    "effective_pay_amount": "50.90",
    "all_commission": "16.80",
    "settle_commission": "0.00",
    "today_all_report_record_num": 0,
    "today_effective_report_record_num": 0
  } }
```

### 3.2 报单记录列表（重点）

```
GET /user/reportRecord/index?trade_id=6918795656252369985&page=1&pageSize=10
Authorization: Bearer <token>
```

> 注意：列表接口是 `/user/reportRecord/index`，**不是** `/list`（`/list` 会 404）。

返回 `data.items[]`（每条 = 报单记录 + 内嵌 `order` 订单对象）：

**记录层字段**：

| 字段 | 含义 |
|---|---|
| `id` / `user_id` | 记录 ID / 用户 ID |
| `trade_id` | 订单号 |
| `commission_rate` | 佣金率（`"33.00"` 字符串） |
| `commission` | 佣金 |
| `bind_status` | 绑定状态（`2`=已绑定） |
| `settle_status` | 结算状态（`1`=未结算） |
| `settle_amount` / `settle_time` | 结算金额 / 结算时间 |
| `remark` / `self_remark` | 备注 / 自定义备注 |
| `out_trade_no` | 外部订单号 |
| `created_at` | 报单时间 |
| `discount` | 折扣（`"67"`） |
| `apply_time` / `apply_status` / `apply_process_time` | 申请（返利）相关 |
| `extra_subsidy_rate` / `extra_subsidy_amount` | 额外补贴率 / 金额 |
| `is_apply` | 是否申请 |
| `delete_time` | 删除时间 |

**内嵌 `order` 对象字段**：

| 字段 | 含义 |
|---|---|
| `id` / `trade_id` | 订单 ID / 订单号 |
| `pay_price` | 实付价（`"50.90"`） |
| `commission_rate` | 订单佣金率（`"37.87"`） |
| `commission` / `total_commission` | 佣金 / 总佣金 |
| `item_title` | 商品标题 |
| `shop_name` | 店铺名 |
| `item_img` | 商品图 |
| `product_id` | 商品 ID |
| `flow_point` | 流程节点（`PAY_SUCC` 等） |
| `item_num` | 商品数量 |
| `item_pay_amount` / `total_pay_amount` | 单品实付 / 总实付（分） |
| `ads_split_rate` / `ads_estimated_commission` | 广告分成率 / 预估佣金（分） |
| `order_create_time` / `order_insert_time` / `pay_success_time` | 下单 / 入库 / 支付成功时间 |
| `update_time` / `confirm_time` / `settle_time` | 更新 / 确认 / 结算时间 |
| `refund_time` / `refund_amount` | 退款时间 / 退款金额 |
| `after_sales_status` | 售后状态 |
| `wechat_mini_app_link` | 返利链接（`weixin://dl/business/?t=...`） |
| `risk_type` | 风险类型（`0`=无） |
| `order_type` | 订单类型 |
| `order_order_desc` | 订单状态描述（`支付完成`） |

**分页**：`data.pageInfo` = `{ total, currentPage, totalPage }`。

#### 实测返回（节选）

```json
{ "msg": "SUCCESS", "code": 200,
  "data": {
    "items": [ {
      "id": 296138, "user_id": 19841, "trade_id": "6918795656252369985",
      "commission_rate": "33.00", "commission": "16.80",
      "bind_status": 2, "settle_status": 1,
      "created_at": "2026-10-22 18:30:35", "discount": "67",
      "apply_status": 1, "is_apply": 1,
      "order": {
        "id": 261945, "trade_id": "6918795656252369985",
        "pay_price": "50.90", "commission_rate": "37.87", "commission": "19.27",
        "item_title": "【蔡徐坤代言】BUV绿泥洗面奶控油深层清洁细腻毛孔去闭口男女通用",
        "shop_name": "BUV笔薇官方旗舰店",
        "item_img": "https://p3-aio.ecombdimg.com/obj/ecom-shop-material/jpeg_m_...",
        "product_id": "3632234840075719990",
        "flow_point": "PAY_SUCC", "item_num": 1,
        "item_pay_amount": 5090, "total_pay_amount": 5090,
        "ads_split_rate": "0.3787", "ads_estimated_commission": 1927,
        "order_create_time": "2026-10-22 18:17:29",
        "pay_success_time": "2026-10-22 18:17:41",
        "after_sales_status": 1, "risk_type": 0, "order_type": 1,
        "wechat_mini_app_link": "weixin://dl/business/?t=TzhaxLFbCnc",
        "order_order_desc": "支付完成"
      }
    } ],
    "pageInfo": { "total": 1, "currentPage": 1, "totalPage": 1 }
  } }
```

### 3.3 报单记录其它接口

| 接口 | 方法 | 说明 |
|---|---|---|
| `/user/reportRecord/commit` | POST | 提交/认领报单 |
| `/user/reportRecord/import` | POST | 导入报单 |
| `/user/reportRecord/applyRebate` | POST | 申请返利 |
| `/user/reportRecord/updateSelfRemark` | POST | 修改自定义备注 |
| `/user/reportRecord/export` | GET | 导出 |

---

## 4. 订单（order）接口

| 接口 | 方法 | 说明 |
|---|---|---|
| `/user/order/index` | GET | 订单列表 |
| `/user/order/summary` | GET | 订单汇总 |
| `/user/order/userOrderSummary` | GET | 用户订单汇总 |
| `/user/order/import` | POST | 订单导入 |
| `/user/order/asynExport` | POST | 异步导出 |
| `/user/order/exportAliPay` | GET | 支付宝导出 |
| `/user/order/exportBatchSettlement` | GET | 批量结算导出 |
| `/user/order/batchSettlement` | POST | 批量结算 |
| `/user/order/settlement` | POST | 结算 |
| `/user/order/rollbackSettlement` | POST | 回滚结算 |
| `/user/order/extraSubsidy` | POST | 额外补贴 |
| `/user/order/batchDel` / `del` | POST | 批量删除 / 删除 |
| `/user/order/updateSelfRemark` / `batchUpdateSelfRemark` | POST | 修改备注 |
| `/user/order/batchUpdateSettleTime` | POST | 批量修改结算时间 |
| `/user/order/updateAfterSalesStatus` | POST | 更新售后状态 |
| `/user/exportTasks/index` | GET | 导出任务列表 |

---

## 5. 其它接口（逆向清单）

**子账号 / 代理**：

| 接口 | 方法 |
|---|---|
| `/user/subAccount`、`/user/createSubAccount`、`/user/updateSubAccount`、`/user/deleteSubAccount` | GET / POST |
| `/user/getListByFromSubUserId` | GET |
| `/user/bindSubUser` | POST |
| `/user/setAgentUser`、`/user/setAgentCommissionMode`、`/user/updateTeam` | POST |
| `/user/changeIsCreateAgent`、`/user/changeStatus`、`/user/changePassword` | POST |

**配置 / 佣金 / 支付宝**：

| 接口 | 方法 |
|---|---|
| `/user/config/getValue`、`/user/config/setValue` | GET / POST |
| `/user/config/getCommissionRule`、`/setCommissionRule`、`/getRobotCommissionRule`、`/setRobotCommissionRule` | GET / POST |
| `/user/config/getBackendLink`、`/getH5Link`、`/getOrderQueryLink` | GET |
| `/user/modifyCommissionRate`、`/user/modifyDyCodeCommissionRate`、`/user/batchModifyCommissionRate` | POST |
| `/user/modifyAlipayInfo` | POST |

**商品定制佣金 / 直播订阅**：

| 接口 | 方法 |
|---|---|
| `/user/goodsCustomCommission/index`、`/save`、`/delete` | GET / POST |
| `/user/liveOrderSubscription/index`、`/save` | GET / POST |
| `/user/liveOrderPushLog/index` | GET |
| `/user/liveOrderPushTemplate/defaultTemplate`、`/getByUserId`、`/updateByUserId` | GET / POST |

**其它**：`/operationLog`、`/commissionSettings`、`/product`、`/profile`、`/promotion`、`/rankingList`、`/subscriptionPush`、`/userManagement`、`/userOrderSubmission`、`/user/operationLog/index`、`/user/operationLog/moduleOptions`、`/user/index`、`/user/setRemark`。

---

## 6. 三平台对比速查

| | DXT | FSG | ZDS |
|---|---|---|---|
| Base URL | `ch.miro13141927.com/api` | `ats.lanjingads.com/prod-api` | `api.subsidy.product.fudai.life` |
| 框架 | 自研 | 若依 RuoYi | 自研 |
| 成功码 | `"0000"`（字符串） | `200`（数字） | `200`（数字） |
| 登录 | 验证码 `{userName,password,code,uuid}` | 验证码 + `rid` 主账号ID | **无验证码** form `{username,password,from_uid}` |
| 订单查询 | POST `/orders/claim/search` body=JSON数组 | POST `/orders/report/list` body=JSON数组 | **GET** `/user/reportRecord/index` query `trade_id` |

---

## 7. 附录：代码侧已封装

`com.shangcheng.zds.service.ZdsClient` 已封装：`login()`、`getUserInfo()`、`searchItems()`、`orderRanking(token, type)`（商品排行榜）、`reportRecordIndex(token, tradeId)`（报单记录列表）、`reportRecordCommit(token, tradeId)`（提交/认领报单，form 提交 `trade_id`，失败不影响查单）。

`ZdsAuthService` 主要方法：

- `searchItems(keyword, current, size)`：高佣产品库搜索，过滤 `ad_type != 2`，返回 `shopName`（author_name）、`brand`（shop_name）、`productId`（上游 **`product_id`**，19 位商品 id）、`title`、`commissionRate`（commission_split）、`shareLink`（wechat_url）、`expireTime`。
- `rankingList(type)`：商品排行榜，按 `author_name + wechat_url` 去重，**`productId` 置空**（排行榜无 id）。
- `refreshCandidates(keyword)`：店铺口令刷新候选，返回 `shopName / productId / recordId / title / shareLink / expireTime / commissionRate`（**按完整直播间名会返回多个商品**，由调用方按「佣金高 → 失效最晚」挑选）。

> **字段陷阱（2026-10 修正）**：上游 `id` 是**转链记录 id**（每次重新生成口令就变，7 位），`product_id` 才是真正的**商品 id**（19 位）。
> 早期代码误把 `id` 存进 `shop.productId`，导致「有 pid 就按 id 匹配 → 永远匹配不上」。
> 另外：`author_name` = 直播间、`shop_name` = 店铺、`wechat_url` = **商品级**微信口令（上游没有直播间级链接）。
> 19 位 `product_id` 可以直接当 `product_id_or_name` 关键词反查（实测精确命中）。

店铺口令刷新（`com.shangcheng.service.ShopRefreshService`，每 2 小时一次）对 zds 走专用逻辑：

- 有 `productId`（19 位）→ **反查**：`product_id_or_name=<pid>`，取 `product_id` 相等里**佣金最高**的一条（佣金相同取 `expire_time` 最新）；
- 反查无结果 / 无 pid → 按（直播间名 + 标题）匹配：标题归一化相等 → 标题相似度 ≥0.85 且唯一；
- 仍失败 → 同 `author_name` 的候选里**按佣金高优先、佣金相同取 `expire_time` 最晚**挑一条（链接是商品级，同直播间任一商品可接受）；
- 全失败 → `missCount+1`，连续 3 次 → `offline=1`（客户页隐藏），过期超 10 天自动删除。

三平台统一报单编排见 `com.shangcheng.service.ReportService`。
