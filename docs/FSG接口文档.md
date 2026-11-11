# FSG 接口文档（AdTouch 电商工作平台 · 分销端）

> 总入口：功能 / 页面 / 接口总览见 [`系统使用手册.md`](./系统使用手册.md)；AI 开发用 [`AI-开发速查.md`](./AI-开发速查.md)。改代码涉及流程/字段时必须同步更新文档。

> 本文档记录「FSG」返利平台上游接口的逆向结果，供后端对接使用。
> 结构与 `DXT接口文档.md` 保持一致；ZDS 接入后另建 `ZDS接口文档.md`。

---

## 1. 基础信息

| 项 | 值 |
|---|---|
| Base URL | `https://ats.lanjingads.com` |
| 框架 | 若依（RuoYi），统一前缀 `/prod-api` |
| 协议 | HTTPS / JSON |
| 认证方式 | 请求头 `Authorization: Bearer <token>` |
| 登录接口 | `POST /prod-api/login`（需验证码 + 主账号 ID） |
| token 存储 | `data/shangcheng/fsg/session.json` |

### 1.1 统一响应结构

```json
{ "code": 200, "msg": "操作成功", "data": { } }
```

- `code`：`200` 成功；`500` 失败（`msg` 多为「系统异常,请刷新当前页面后再次使用.」）。
- 与 DXT 不同：**成功码是数字 `200`，不是字符串 `"0000"`**。

### 1.2 子账号登录的特殊点

FSG 登录需要**主账号 ID（`rid`）**，与 DXT 不同：

```
POST /prod-api/login
Body: { "username": "子账号名", "password": "***", "code": "验证码", "uuid": "验证码uuid", "rid": "主账号ID" }
```

---

## 2. 认证登录接口

### 2.1 获取验证码

```
GET /prod-api/captchaImage
```

无鉴权。返回顶层含 `img`（纯 base64，无 data 前缀）、`uuid`、`captchaEnabled`。

### 2.2 登录

```
POST /prod-api/login
Content-Type: application/json

Body: { "username": "...", "password": "...", "code": "...", "uuid": "...", "rid": "..." }
```

成功返回 `{ "code": 200, "token": "..." }`。

### 2.3 用户信息

```
GET /prod-api/getInfo
Authorization: Bearer <token>
```

返回 RuoYi 风格用户信息：`userId`、`userName`、`phonenumber`、`email`、`dept`、`gtoken` 等。

---

## 3. 选品库接口

### 3.1 选品库搜索

```
GET /prod-api/product/repository/list?pageNum=1&pageSize=20&sort=C&kw=&bid=&cid=
Authorization: Bearer <token>
```

| 参数 | 说明 |
|---|---|
| `pageNum` | 页码（从 1 开始） |
| `pageSize` | 每页条数 |
| `sort` | 排序：`C`=佣金比例 / `T`=最新 |
| `kw` | 关键词（**空值必须省略**，不能传空串） |
| `bid` | 品牌 ID（空值省略，上游按数字解析） |
| `cid` | 分类 ID（空值省略） |

返回：`{ code:200, total, rows:[ { shopName, productCommission, productUrl, ... } ] }`。

> 注意：`bid`/`cid` 传 `""` 会报 `For input string`，所以空值必须省略该参数。

---

## 4. 订单接口

> 均需 `Authorization: Bearer <token>`。RuoYi 的 request 封装会自动拼 `/prod-api` 前缀。

### 4.1 报单查询（重点）

```
POST /prod-api/orders/report/list
Content-Type: application/json

Body: ["订单号1", "订单号2", ...]   ← 必须是 JSON 数组！
```

**关键点：请求体是订单号字符串数组，不是对象。** 传 `{...}` 对象会返回 `code=500 系统异常`。

- 一次最多查 **50** 个订单号。
- 订单号规则：`/^\d{5,21}$/`（纯数字，常见 19 位）。

返回 `data` 为数组，每条订单字段：

| 字段 | 类型 | 含义 |
|---|---|---|
| `orderId` | String | 订单号 |
| `status` | Int | 报单状态（`1`/`4` 为已跟单，见下方说明） |
| `shopName` | String | 店铺名 |
| `productName` | String | 商品名 |
| `afterSalesStatus` | String | 售后状态（`"1"` 等） |
| `flowPoint` | String | 流程节点（如 `支付完成`） |
| `totalPayAmount` | Number | 实付金额 |
| `itemNum` | Int | 商品数量 |
| `requestOrderCount` | Int | 请求订单数 |
| `wechatMiniAppLink` | String | 微信小程序返利链接（`weixin://dl/business/?t=...`） |
| `riskType` | Int | 风险类型（`0` = 无） |
| `orderCreateTime` | String | 下单时间 `yyyy-MM-dd HH:mm:ss` |
| `updateTime` | String | 更新时间 |
| `reportingTime` | String | 报单时间 |
| `reportingMethod` | Int | 报单入口：`0`=无 / `1`=H5报单 / `2`=PC报单 |
| `ownerAccountName` | String | 归属账号 |

**`status` 状态说明**：前端初始展开条件为 `status===1 || status===4`（即「已跟单/已报单成功」一类的正常态）。

> ⚠️ **退款不改 `status`（2026-11 实测）**：订单退款后 `status` 仍为 `1`，只体现在
> `flowPoint = "退款"`、`afterSalesStatus` 由 `"1"`（正常）变为其它值（实测 `"2"`）、`totalPayAmount` 归 `0.0`、`updateTime` 更新。
> 因此「是否仍是跟单」**不能只看 `status`**：`com.shangcheng.service.ReportService.fsgFollowing()` 的判据为
> `status ∈ {1,4}` **且** 非退款信号（`flowPoint` 含「退款/退货」或 `afterSalesStatus` 非空且 ≠ `"1"`）；命中退款 → 返回 `false`，
> 由退款反查把 `lcms_order.status` 置「被退款」+ `order_record.refundDetected=1`。
> 实例：`6919165201687063825` → `status=1` 但 `flowPoint="退款"`、`afterSalesStatus="2"`、`totalPayAmount=0.0`。
> 注意：`ReportService.queryFsg()`（报单落库）仍只按 `status ∈ {1,4}` 记为「已跟单」，退款由后续反查修正（本次只改了反查逻辑）。

#### 实测返回示例

```json
{ "msg": "操作成功", "code": 200,
  "data": [ {
    "orderId": "6918814163938651654",
    "status": 1,
    "shopName": "PRAMY柏瑞美官方旗舰店",
    "productName": "PRAMY/柏瑞美定妆喷雾8瓶囤货装持久定妆保湿控油便携带粉彩风",
    "afterSalesStatus": "1",
    "flowPoint": "支付完成",
    "totalPayAmount": 125.9,
    "itemNum": 1,
    "requestOrderCount": 0,
    "wechatMiniAppLink": "weixin://dl/business/?t=XkhL4Q54Oyr",
    "riskType": 0,
    "orderCreateTime": "2026-10-23 02:35:06",
    "updateTime": "2026-10-23 02:37:00",
    "reportingTime": "2026-10-23 03:08:09",
    "reportingMethod": 2,
    "ownerAccountName": "当前帐号"
  } ] }
```

### 4.2 订单查询

```
POST /prod-api/orders/query/list
Content-Type: application/json

Body: { "orderId": "多个ID用逗号/回车/空格分隔", ... }
```

返回表格字段：`orderId`（订单号）、`thirdPartyUid`（推手UID，仅特定账号显示）、`brandName`（品牌）、`shopName`（店铺）、`productName`（商品名）等。

### 4.3 订单记录

```
GET /prod-api/orders/record/list?pageNum=1&pageSize=10&userId=&date=
```

| 参数 | 说明 |
|---|---|
| `pageNum` / `pageSize` | 分页 |
| `userId` | 用户 ID |
| `date` | 日期 |

### 4.4 密钥管理

```
GET  /prod-api/orders/key/list   列表（params）
POST /prod-api/orders/key        新增（data）
PUT  /prod-api/orders/key        修改（data）
```

### 4.5 订单导入

```
GET  /prod-api/orders/import/list            导入列表
POST /prod-api/orders/import/importData     导入数据（multipart）
GET  /prod-api/orders/template/orders_template.xlsx   模板下载
```

---

## 5. 报单（reporting）接口

### 5.1 报单查询列表

```
GET /prod-api/reporting/query/list?pageNum=1&pageSize=10&orderIds=&flowPoint=&childUserId=&guestUserId=&beginDate=&endDate=&...
```

查询表单字段（前端初始化示例）：

```js
{ pageNum:1, pageSize:10, orderIds:null, flowPoint:null,
  childUserId:null, guestUserId:null, beginDate:null, endDate:null, ... }
```

### 5.2 报单查询用户

```
GET /prod-api/reporting/query/users
```

### 5.3 报单查询汇总

```
GET /prod-api/reporting/query/total   （params，同 5.1 的查询对象）
```

返回 `data`：`counter`（数量）、`total_pay`（总实付）、`channel_split_rate_total`（渠道分成总额）等。

### 5.4 报单查询导出

```
GET /prod-api/reporting/query/export   （下载，blob）
```

### 5.5 批量报单

```
GET  /prod-api/reporting/batch/list    批量报单列表
POST /prod-api/reporting/batch/import 批量导入（multipart，xls/xlsx，单次最大 3000 条）
```

---

## 6. 附录：代码侧已封装

`com.shangcheng.fsg.service.FsgClient` 已封装：`getCaptcha()`、`login()`、`getUserInfo()`、`searchItems()`、`reportList(List<String>)`（报单查询，body 为订单号数组）。

`FsgAuthService` 另提供 `currentToken()` 供报单服务复用。三平台统一报单编排见 `com.shangcheng.service.ReportService`。
