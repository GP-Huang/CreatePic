# DXT 接口文档（动心通 / MIRO 报单系统）

> 总入口：功能 / 页面 / 接口总览见 [`系统使用手册.md`](./系统使用手册.md)；AI 开发用 [`AI-开发速查.md`](./AI-开发速查.md)。改代码涉及流程/字段时必须同步更新文档。

> 本文档记录「动心通（DXT）」返利平台上游接口的逆向结果，供后端对接使用。
> 后续接入 FSG、ZDS 时，参照本文档分别新建 `FSG接口文档.md`、`ZDS接口文档.md`。

---

## 1. 基础信息

| 项         | 值                                       |
| ---------- | ---------------------------------------- |
| Base URL   | `https://ch.miro13141927.com/api`      |
| 协议       | HTTPS / JSON                             |
| 认证方式   | 请求头 `Authorization: Bearer <token>` |
| 登录接口   | `POST /auth/login`（需验证码）         |
| token 存储 | `data/shangcheng/dxt/session.json`     |

### 1.1 统一响应结构

所有接口返回统一结构：

```json
{ "code": "0000", "msg": "操作成功", "data": { } }
```

- `code`：`"0000"` 成功；其它为失败（如 `"500"` = 操作失败）。
- `msg`：提示信息。
- `data`：业务数据（成功时才有意义）。

> 注意：HTTP 状态码通常都是 `200`，业务成败看 `code` 字段。

### 1.2 登录态校验

`GET /auth/getUserInfo` 返回当前用户信息，其中 `buttons` 数组即当前账号拥有的功能权限码：

```
account:child:list / add / edit / disable / commission / permission
catalog:item:list / catalog:item:favorite
orders:query:list / orders:query:export
orders:claim:search / orders:claim:report
orders:batch:import / orders:batch:list
```

---

## 2. 认证登录接口

### 2.1 获取验证码

```
GET /auth/captcha
```

无参数、无鉴权。

返回：

```json
{ "code": "0000", "data": { "uuid": "xxx", "img": "base64图片" } }
```

- `uuid`：本次验证码标识，登录时必须回传。
- `img`：base64 图片，前端直接展示。

### 2.2 登录

```
POST /auth/login
Content-Type: application/json

Body: { "userName": "13155870330", "password": "****", "code": "验证码", "uuid": "验证码uuid" }
```

返回：

```json
{ "code": "0000", "data": { "token": "...", "refreshToken": "..." } }
```

### 2.3 用户信息

```
GET /auth/getUserInfo
Authorization: Bearer <token>
```

返回 `data`：

| 字段                  | 含义                             |
| --------------------- | -------------------------------- |
| `userId`            | 用户 ID                          |
| `userName`          | 用户名（手机号）                 |
| `roles`             | 角色数组（如 `["R_CHANNEL"]`） |
| `buttons`           | 功能权限码数组                   |
| `commissionRate`    | 佣金率系数（如 `1` = 100%）    |
| `subsidyRate`       | 补贴率                           |
| `repositoryDisplay` | 仓库显示开关                     |

---

## 3. 选品库接口

### 3.1 商品 / 店铺搜索

```
GET /catalog/items?current=1&size=20&categoryId=&brandId=&keyword=&sort=commission&favorite=
Authorization: Bearer <token>
```

| 参数           | 说明                        |
| -------------- | --------------------------- |
| `current`    | 页码（从 1 开始）           |
| `size`       | 每页条数                    |
| `categoryId` | 分类 ID（可空）             |
| `brandId`    | 品牌 ID（可空）             |
| `keyword`    | 关键词（可空）              |
| `sort`       | 排序（默认 `commission`） |
| `favorite`   | 是否只看收藏（可空）        |

返回 `data`：

```json
{ "total": 5806, "current": 1, "cacheSize": 5806, "size": 1,
  "records": [ {
    "id": 803550,
    "shopName": "东阿阿胶人参专卖店直播间",
    "itemName": "商品名",
    "brandId": 23096, "brandName": "东阿阿胶",
    "categoryId": 10012, "categoryName": "保健",
    "commissionRate": 44.0,
    "subsidyRate": 0.0,
    "shareLink": "weixin://dl/business/?t=xxx",
    "coverUrl": "https://..."
  } ] }
```

---

## 4. 订单接口

> 以下接口均需 `Authorization: Bearer <token>`。

### 4.1 订单认领查询（重点）

```
POST /orders/claim/search
Content-Type: application/json

Body: ["订单号1", "订单号2", ...]   ← 必须是 JSON 数组！
```

**关键点：请求体是订单号字符串数组，不是对象。** 传 `{...}` 对象会返回 `code=500 操作失败`。

- 一次最多查 **50** 个订单号。
- 订单号规则：`/^\d{5,21}$/`（纯数字，常见为 19 位抖音订单号）。

返回 `data` 为数组，每条订单字段：

| 字段                    | 类型   | 含义                                        |
| ----------------------- | ------ | ------------------------------------------- |
| `orderId`             | String | 订单号                                      |
| `status`              | Int    | 认领状态码（见下表）                        |
| `statusText`          | String | 状态文字                                    |
| `shopName`            | String | 店铺名                                      |
| `productName`         | String | 商品名                                      |
| `link`                | String | 返利链接（`weixin://dl/business/?t=...`） |
| `productImg`          | String | 商品图 URL                                  |
| `orderStatus`         | String | 订单状态（如 `PAY_SUCC`）                 |
| `orderAmount`         | Number | 订单金额                                    |
| `payAmount`           | Number | 实付金额                                    |
| `quantity`            | Int    | 数量                                        |
| `estimatedCommission` | Number | 预估佣金                                    |
| `commissionRate`      | Number | 佣金率（百分数，如 `35` = 35%）           |
| `subsidyRate`         | Number | 补贴率                                      |
| `createdAt`           | String | 下单时间 `yyyy-MM-dd HH:mm:ss`            |
| `reportedAt`          | String | 报单时间                                    |
| `updatedAt`           | String | 更新时间                                    |
| `message`             | String | 备注 / 消息                                 |
| `refundStatus`        | Int    | 退款状态                                    |

**`status` 认领状态码对照**（从前端 JS 归纳）：

| status | 含义                |
| ------ | ------------------- |
| `1`  | 已跟单              |
| `2`  | 已丢单（lost）      |
| `3`  | 已被认领（taken）   |
| `4`  | 已跟单（与 1 同组） |
| `8`  | 查询中（querying）  |
| `9`  | 待处理（pending）   |

#### 实测返回示例

```json
{ "code": "0000", "msg": "操作成功",
  "data": [ {
    "orderId": "6930768330927996871",
    "status": 1,
    "statusText": "已跟单",
    "shopName": "PRAMY柏瑞美官方旗舰店",
    "productName": "PRAMY/柏瑞美定妆喷雾经典8瓶囤货装保湿补水控油便携带粉彩风",
    "link": "weixin://dl/business/?t=pppjASf14dr",
    "productImg": "https://p3-aio.ecombdimg.com/obj/ecom-shop-material/jpeg_m_718e746a51ddf3dc05d92098bade212d_sx_345149_www800-800",
    "orderStatus": "PAY_SUCC",
    "orderAmount": 127.90,
    "payAmount": 127.90,
    "quantity": 1,
    "estimatedCommission": 46.04,
    "commissionRate": 35,
    "subsidyRate": 1.0,
    "createdAt": "2026-10-24 10:45:35",
    "reportedAt": "2026-10-24 12:29:21",
    "message": "已跟单",
    "refundStatus": 1,
    "updatedAt": "2026-10-24 12:29:21"
  } ] }
```

### 4.2 订单认领报单

```
POST /orders/claim/report
Content-Type: application/json

Body: ["订单号1", "订单号2", ...]   ← 同样是数组
```

用于「报单」（认领某订单）。参数与返回结构同 `claim/search` 类似。

### 4.3 订单查询

```
GET /orders/query/list       查询参数（分页/筛选，待补全）
GET /orders/query/summary    汇总
GET /orders/query/today-stats     今日统计
GET /orders/query/today-trend     今日趋势
GET /orders/query/today-flow-stats 今日流水统计
GET /orders/query/children   子账号/下级
GET /orders/query/export     导出（responseType=blob）
```

### 4.4 订单关联

```
GET /orders/related/list      查询参数
GET /orders/related/summary   汇总
GET /orders/related/accounts  关联账号列表
GET /orders/related/export    导出（blob）
```

### 4.5 批量导入

```
POST /orders/batch/import
Content-Type: multipart/form-data

FormData: file=<文件>, type=<类型>
```

---

## 5. 附录：代码侧已封装

`com.shangcheng.dxt.service.DxtClient` 已封装：`getCaptcha()`、`login()`、`getUserInfo()`、`searchItems()`、`claimSearch(token, List<String>)`（订单认领查询）、`claimReport(token, List<String>)`（订单认领报单，body 均为订单号数组）。

`DxtAuthService` 另提供 `currentToken()` 供报单服务复用。三平台统一报单编排见 `com.shangcheng.service.ReportService`。
