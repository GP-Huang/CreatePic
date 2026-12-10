# BPS 接口文档（bd-pc.bpsheab.com）

> 本文档记录「BPS（bpsheab）」平台上游接口的逆向结果，供后端对接使用。
> 本平台接入**选品 + 报单**（`market='bps'` 的店铺 + 报单）。
> **报单没有独立页面/接口**：与 DXT/FSG/ZDS 一样，在**提交订单**（取号 / 改单）时由 `ReportService` 统一调上游（`submitBps` 提交、`queryBps` 取明细）。上游字段见第 6 节。
> 代码位置：`src/main/java/com/shangcheng/bps/`，前端 `/shangcheng/bps/index.html`。

---

## 1. 基础信息

| 项 | 值 |
|---|---|
| 管理端页面 | `https://bd-pc.bpsheab.com`（Vue SPA） |
| API Base URL | `https://api.bpshe.com/` |
| 协议 | HTTPS / JSON |
| 测试账号 | `2234567890` / `123456`（配置于 `application.yml` 的 `bps.username` / `bps.password`） |
| 响应结构 | `{"errCode": 0, "errMsg": "成功", "data": {...}}`，`errCode == 0` 为成功 |
| 登录态 | 请求头 `Authorization: <auth>`（登录返回的 `data.auth`） |

### 1.1 必须带的请求头

```
Authorization: <data.auth>
UserId: <data.account.id>
AppId: vh
osType: h5
```

> `Authorization` **不加 `Bearer` 前缀**（与 DXT 不同）。

---

## 2. 登录

```
POST https://api.bpshe.com/account/account/login
Content-Type: application/json;charset=utf-8
Header: AppId: vh  osType: h5

{"loginType":"password","mobile":"2234567890","password":"123456"}
```

返回（实测）：

```json
{ "errCode": 0, "errMsg": "成功",
  "data": {
    "isNeedBindWx": 1,
    "auth": "UBOLu8pIA1P1IRHM48TCPzIbxYQs8oac...",   ← 后续请求的 Authorization
    "account": { "id": "3056867163393280", "nickName": "1111",
                 "mobilePhone": "2234567890", "invitationCode": "98cc8219" }
  } }
```

- 无验证码，`loginType=password` 直接登录
- token 失效时重新调一次登录即可（本项目 `BpsAuthService.ensureToken()` 自动处理）

---

## 3. 选品库（直播间商品）

```
GET https://api.bpshe.com/mall/klLiveRoomProduct/queryKlLiveRoomProductQdH5Page
    ?current=1&pageSize=50
```

### 3.1 请求参数

| 参数 | 说明 |
|---|---|
| `current` | 页码（从 1 开始） |
| `pageSize` | 每页条数，**实测 50 可用**（`size` 参数无效，固定回 10） |
| `brandName` | **精确**品牌名过滤（如 `心相印` → 3 条） |
| `liveRoomName` | **精确**直播间名过滤（必须传完整名称，如 `心相印抽纸官方直播间直播间`） |
| `categoryId` | 品类过滤（如 `PL2025030117131811` = 个护，715 条） |

> `keyword` / `name` / `searchKey` **无效**（传了也返回全量）。平台没有模糊搜索接口，模糊匹配只能本地做。

### 3.2 返回

```json
{ "errCode": 0, "errMsg": "成功",
  "data": { "total": 2331, "size": 10, "current": 1, "pages": 234,
            "records": [ { ... } ] } }
```

实测：`total = 2331`（商品数，**不是直播间数**；同一直播间可有多个商品，需按 `liveRoomName` 去重）。

单条记录字段（实测全量）：

| 字段 | 含义 |
|---|---|
| `liveRoomId` | 直播间 ID（如 `BBJ20261029183510235`） |
| `liveRoomName` | **直播间名 = 店铺名**（如 `心相印抽纸官方直播间直播间`），落 `shop.shopName` |
| `brandName` | **品牌名**，落 `shop.logo` |
| `categoryId` / `categoryName` | 品类（如 `家居`） |
| `productName` | 商品名 |
| `mainImage` / `productImage` | 商品主图 |
| `miniapp` | **口令链接**（`weixin://dl/business/?t=xxx`），落 `shop.shareLink` |
| `signalPass` | 口令 + 文案（含商品名，前端可直接复制） |
| `validStartTime` / `validEndTime` | 口令有效期（`yyyy-MM-dd HH:mm:ss`），落 `shop.expireTime` |
| `validDate` | 有效期日期（`20261029`） |
| `douyinPrice` | 抖音价 |
| `backendCommission` | 后台佣金（实测 `36100`，单位非元，未使用） |
| `commissionRate` | **返利率，实测为 `null`** → 本商城统一按 **0%** 展示 |
| `commission` / `standardCommission` / `sdCommission` / `blCommission` | 各类佣金，多为 null/0 |
| `userCommissionRate` / `userRebate` / `userRebateStr` | 用户佣金率 / 返利（未使用） |
| `h5Show` / `dataSource` / `isCollect` / `isExtended` | 展示/来源标记 |
| `accountName` | 上游录入人（不对外） |

### 3.3 品牌与品类列表

| 接口 | 说明 |
|---|---|
| `GET mall/klLiveRoomProduct/getBrandList` | 全部品牌名数组，实测 **7016 个**（无分页） |
| `GET mall/klProductCategory/queryKlProductCategoryPage?current=1&size=50` | 品类分页：`categoryId / categoryName / liveRoomCount / dyCat`，实测 11 个 |

---

## 4. 本项目的对接策略

| 项 | 做法 |
|---|---|
| 登录 | 用 `bps.username/password` 自动登录（**无需人工识别验证码**），token 存 `data/shangcheng/bps/session.json` |
| 选品搜索（页面搜索框：店铺 / 品牌 / 品类） | ① `brandName=<kw>` 精确 → ② `liveRoomName=<kw>` 精确 → ③ 拉前 4 页（200 条）本地做 contains 匹配 |
| 去重 | 按 `liveRoomName` 去重，同一直播间保留 `validEndTime` 最新的一条 |
| 返利百分比 | **固定 0%**（上游 `commissionRate` 为 null） |
| 落库 | `shop` 表 `market='bps'`：`shopName=liveRoomName`、`logo=`**用户在下拉里手选的本地品牌**、`shareLink=miniapp`、`expireTime=validEndTime`、`commissionRate=0` |
| 品牌 | **绝不自动新建**。上游 `brandName` 常是店铺/达人相关名（如「PRAMY柏瑞美美妆授权号」），不能当品牌用；下拉只列本地 `brand` 表（`market='bps'`），只有当上游名与本地某个品牌**完全一样**时才自动选中，否则留「请选择品牌」等人工选 |
| 口令刷新 | **已接入**（2026-12-11）：`ShopRefreshService.refreshBps()` 每 2 小时把每个店铺的**完整直播间名**当关键词重查一次（复用选品分页 API，无新接口），`liveRoomName` 完全同名 / 清洗后同名 → 取 `validEndTime` 最新一条 → 回写 `shareLink`(`miniapp`) + `expireTime`；未命中 `missCount+1`，3 轮后离线 |
| 报单 | **已接入**：`ReportService.submitBps/queryBps`（提交订单时自动报，见第 6 节） |
| 跟单 / 退款反查 | **不做**（`stillFollowing` 暂无 bps 分支） |

---

## 5. 接口清单（本项目用到的）

| 方法 | 路径 | 用途 |
|---|---|---|
| POST | `/api/bps/status` → 见 GET `/status` | 登录状态 |
| GET | `/api/bps/catalog/items?keyword=&categoryId=` | 选品搜索 |
| GET/POST/DELETE | `/api/bps/brands`、`/api/bps/brands/{logo}` | 品牌维护 |
| GET/POST/DELETE | `/api/bps/shops`、`/api/bps/shops/{shopName}` | 店铺（落 `shop` 表） |

> 报单不在本控制器：由 `com/shangcheng/service/ReportService` 统一处理（见第 6 节）。

---

## 6. 报单 / 订单查询 / 退款（2026-11-20 实测逆向）

### 6.1 能力矩阵

| 能力 | 上游接口 | 代码 | 状态 |
|---|---|---|---|
| 登录 | `POST account/account/login` | `BpsClient.login` | ✅ 已接入 |
| 选品库分页 | `GET mall/klLiveRoomProduct/queryKlLiveRoomProductQdH5Page` | `BpsClient.catalogPage` | ✅ 已接入 |
| 品牌列表 | `GET mall/klLiveRoomProduct/getBrandList` | `BpsClient.brandList` | ✅ 已接入 |
| 品类分页 | `GET mall/klProductCategory/queryKlProductCategoryPage` | `BpsClient.categoryPage` | ✅ 已接入 |
| **报单前查订单** | `POST mall/bdOrderReport/queryOrderSimpleByOrderSnList` | `ReportService.queryBps`（经 `BpsClient.queryOrdersBySn`） | ✅ 已接入 |
| **报单（提交）** | `POST mall/bdOrderReport/addOrderReportWeb` | `ReportService.submitBps`（经 `BpsClient.addOrderReport`） | ✅ 已接入 |
| 报单记录分页 | `GET mall/bdOrderReport/queryOrderReportAllWeb` | 无 | 🔍 已调通，未接 |
| 报单汇总 | `GET mall/bdOrderReport/queryOrderReportAllSum` | 无 | 🔍 已调通，未接 |
| 删除报单 | `POST mall/bdOrderReport/removeOrderReportWeb` | 无 | 🔍 接口存在，未接 |
| 批量退款 | `POST mall/bdOrderReport/refundBatch` | 无 | 🔍 接口存在，未接 |
| 账号角色 | `GET mall/bdOrderReport/getAccountRoleType` | 无 | 🔍 已实测（当前账号 = 4） |
| 口令刷新（换新 `miniapp`） | 复用 `mall/klLiveRoomProduct/queryKlLiveRoomProductQdH5Page` | `ShopRefreshService.refreshBps` | ✅ 已接入（2026-12-11） |
| 供应商侧报单 `mall/supOrderReport/*` | 未逆向 | 无 | ❌ |

> 「已实测」= 用仓库里的账号（`2234567890`）真实调用过；报单两项已接入提交链路，其余仅验证/存在。

### 6.2 报单前：按订单号查订单信息

```
POST https://api.bpshe.com/mall/bdOrderReport/queryOrderSimpleByOrderSnList
Content-Type: application/json;charset=utf-8

{"thirdOrderSnList":["6931702281636510877"]}
```

返回（实测）：

```json
{ "errCode": 0, "errMsg": "成功", "data": { "orderList": [ {
  "thirdOrderSn": "6931702281636510877",
  "reportStatus": 1,
  "goodsName": "万车宝obd汽车检测仪手机版汽车故障obd检测仪器专业版【直播专享】",
  "goodsThumbnailUrl": "https://p9-aio.ecombdimg.com/...",
  "orderAmount": 99.00,                 // ★ 单位：元
  "payTime": 1795160885000,            // 支付时间（毫秒）
  "reportTime": 1795162082000,         // 报单时间（毫秒），未报单为 null
  "wechatMiniAppLink": "weixin://dl/business/?t=1A7jOGm99Zu"
} ] } }
```

调用要点（都是实测踩出来的）：

| 写法 | 结果 |
|---|---|
| `{"thirdOrderSnList":["…"]}` | ✅ 正确 |
| `{"orderSnList":["…"]}` | ❌ `9999 请输入订单编号` |
| `["…"]`（裸数组） | ❌ `9999 网络异常` |

> 支持批量：一次传多个订单号；查不到的号**不会出现在** `orderList` 里。

### 6.3 报单（提交）

> 调用方：`ReportService.submitBps()`（取号保存 / 改单提交时统一调用，**没有对外 REST 接口**）。

```
POST https://api.bpshe.com/mall/bdOrderReport/addOrderReportWeb
Content-Type: application/json;charset=utf-8

{"qdAccountId":3039116664338432,"thirdOrderSnList":["6931702281636510877"]}
```

- 只传 **订单号**，商品名/金额/时间由平台自己查，不用前端传。
- `qdAccountId` = 报单的渠道账号 ID（取自登录返回 `data.account.id`，或已有报单记录的 `qdAccountId`）。

实测错误提示（错误码驱动）：

| 请求体 | 返回 |
|---|---|
| `{}` | `9998 qdAccountId不能为空` |
| `{"qdAccountId":…}` | `9998 订单列表不能为空` |
| `{"qdAccountId":…,"thirdOrderSnList":[…]}` | ✅ `errCode=0` |

返回（字段名是**中文键**，实测）：

```json
{ "errCode": 0, "errMsg": "成功", "data": {
  "总共订单数": 1, "有效订单数": 1, "无效订单数": 0,
  "已导入订单号": [], "无效订单ID": [],
  "重复报单数": 0, "重复报单": [], "重复订单号": [],
  "已被他人报单数": 0, "已被他人报单": [],
  "已被认领": 0, "已被认领订单号": [] } }
```

⚠️ **`errCode=0` 只代表请求成功，不代表报单成功**，必须看 `有效订单数`：

| 场景（实测） | 关键返回 |
|---|---|
| 不存在的订单号 `1111111111111111111` | `有效订单数=0, 无效订单数=1, 无效订单ID=["1111…"]` |
| 已报过的订单号 | `重复报单数=1, 重复报单=["6931…"], 重复订单号=[同], 有效/无效均为 0` |

> 不存在「取消/撤回报单」的常规接口，平台文案是「请联系群内工作人员删除后再让下游重新报单」，对应 `removeOrderReportWeb`（未试）。

### 6.4 `reportStatus` 含义（来自订单查询页过滤标签）

| 值 | 含义 |
|---|---|
| `0` | 查询中 |
| `1` | **已跟单（= 已报单）** |
| `2` | 已丢单（查不到订单；前端把 `null` 归为 2） |
| `3` | 复核中 |

### 6.5 报单记录列表 / 汇总

```
GET mall/bdOrderReport/queryOrderReportAllWeb?current=1&pageSize=2
GET mall/bdOrderReport/queryOrderReportAllSum
```

可用筛选参数（前端表单字段）：`current`、`pageSize`、`thirdOrderSn`、`goodsName`、`reportDate[]`、`orderPayTime[]`、`orderReceiveTime[]`、`reportStatus`、`orderStatus`、`incomeStatus`、`qdAccountId`、`parentQdAccountId`、`downAccountId`、`wechatMiniAppLink`、`riskType`、`qdRemark`、`reportScope`。

记录关键字段（实测）：`orderId`（平台订单 ID）、`thirdOrderSn`（抖音订单号）、`realGoodsId`、`type`（`douyinM2s`）、`goodsName`、`orderAmount`（**分**）、`orderStatus`、`reportAccountId/Name`、`reportTime`、`reportSource`（`WEB`）、`reportType`（`QD`）、`qdReportStatus` / `clientReportStatus`、`shareLink` 类链接字段在 `orderExt` / `wechatMiniAppLink` 里。

### 6.6 单位与错误码（实测）

| 项 | 约定 |
|---|---|
| `queryOrderSimpleByOrderSnList.orderAmount` | **元**（`99.00`） |
| `queryOrderReportAllWeb.orderAmount` | **分**（`9900`） |
| 时间字段 | 毫秒时间戳（`payTime` / `reportTime` / `orderPayTime`） |
| `errCode=0` | 请求成功 |
| `errCode=9998` | 参数校验失败（如 `qdAccountId不能为空`） |
| `errCode=9999` | 业务/网关错误（如 `请输入订单编号`、`网络异常`） |

### 6.7 实测结论：订单号 `6931702281636510877`

| 项 | 值 |
|---|---|
| 类型 | 19 位抖音订单号（`thirdOrderSn`），**不是商品 ID** |
| 是否已报单 | **是**（`reportStatus=1` 已跟单） |
| 商品 | 万车宝obd汽车检测仪手机版汽车故障obd检测仪器专业版【直播专享】 |
| 金额 | 99.00 元 |
| 报单账号 | `1111`（`reportAccountId=3056867163393280`） |
| 支付/报单时间 | 支付 2026-11-20 10:28、报单 2026-11-20 10:48（本地时间） |
| 再报结果 | `重复报单数=1`、`有效订单数=0` → **不能再报** |

> 报单只需要**订单号**；商品 ID（`realGoodsId`）只在订单记录里，选品接口拿不到，也不参与报单。

### 6.8 代码落地情况（2026-11-20 已实现）

> 报单**没有独立页面也没有独立 REST 接口**，与 DXT/FSG/ZDS 完全同一条链路：
> 取号「保存」/ 改单「提交新报单」→ `ReportService.report(orderNo)`
> → `submitAll()`（`submitDxt` / `submitZds` / **`submitBps`**；fsg 查询即报单）
> → `queryDxt` / `queryFsg` / `queryZds` / **`queryBps`** 取明细 → 写 `order_record`。

| 层 | 文件 | 内容 |
|---|---|---|
| 客户端 | `com/shangcheng/bps/service/BpsClient` | `addOrderReport(token,userId,qdAccountId,snList)`（提交）、`queryOrdersBySn(token,userId,snList)`（查），复用 `toData()` / `headers()` |
| 鉴权 | `com/shangcheng/bps/service/BpsAuthService` | 新增 `currentToken()`（无 token 时自动登录，失败返回 null）与 `currentUserId()`；报单的 `qdAccountId` 就用它 |
| 报单链路 | `com/shangcheng/service/ReportService` | `submitBps()` 加入 `submitAll()`；`queryBps()` 加在 dxt→fsg→zds **之后**；`reportStatus==1` 算已跟单；毫秒时间转 `yyyy-MM-dd HH:mm:ss`；店铺名/佣金按返利链接回填本地 `shop` 配置 |
| 页面 | — | **未改动**：`/shangcheng/bps` 仍然只有选品；`/api/bps/**` 无报单接口 |

字段映射（上游 → `OrderRecord`）：

| 上游 | 本地 | 说明 |
|---|---|---|
| `thirdOrderSn` | `orderId` | 抖音订单号 |
| `goodsName` / `goodsThumbnailUrl` | `productName` / `productImg` | |
| `wechatMiniAppLink` | `shareLink` | 并用于反查本地店铺（`findShopByLink("bps", link)`） |
| `orderAmount` | `payAmount` | 该接口单位已经是**元** |
| `payTime` / `reportTime` | `orderCreateTime` / `reportTime` | 毫秒时间戳 → 字符串 |
| `reportStatus==1` | `statusText="已跟单"` | 其它值/查不到 → 返回 null（不走 BPS） |
