# BPS 接口文档（bd-pc.bpsheab.com）

> 本文档记录「BPS（bpsheab）」平台上游接口的逆向结果，供后端对接使用。
> 本平台**只做选品接入**（商家管理 → 落 `shop` 表），不参与报单 / 跟单 / 退款反查。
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
| 口令刷新 | **不做**（未接入 `ShopRefreshService`） |
| 报单 / 跟单 / 退款反查 | **不做** |

---

## 5. 接口清单（本项目用到的）

| 方法 | 路径 | 用途 |
|---|---|---|
| POST | `/api/bps/status` → 见 GET `/status` | 登录状态 |
| GET | `/api/bps/catalog/items?keyword=&categoryId=` | 选品搜索 |
| GET/POST/DELETE | `/api/bps/brands`、`/api/bps/brands/{logo}` | 品牌维护 |
| GET/POST/DELETE | `/api/bps/shops`、`/api/bps/shops/{shopName}` | 店铺（落 `shop` 表） |
