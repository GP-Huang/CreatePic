# AI 开发速查（喂给 AI 用）

> **用法**：每次开发前把本文件喂给 AI（约 3k token）；**不要**整份喂 `系统使用手册.md`（约 2 万+ token）。
> **细节**：按本文末尾「章节索引」只读手册对应小节。
> **冲突**：代码与文档不一致时，**以代码为准**，并立刻修正文档。
> **强制**：改代码涉及字段/表/接口/流程/状态/开关/默认值/校验 → 必须更新文档（见第 9 节）。

---

## 0. 基础

- Spring Boot 3.3.5 / Java 17 / 端口 `8080`
- **会话超时 7 天**（`server.servlet.session.timeout=7d`，2026-12-04 由默认 30 分钟改来；配合员工「扫码换设备」登录，避免一天重登十几次）。Session 存在**内存**，**重启服务 = 所有设备掉线**（已知取舍，暂不引入 Spring Session JDBC）。
- SQLite：`./data/app.db`（`JdbcTemplate`）；建表在各 `*Schema` 的 `@PostConstruct`
- 前端：`src/main/resources/static/**`，纯 HTML/JS，无构建
- **AI 不主动编译/运行**：不执行 `mvn` / `java -jar` / 启动服务，除非用户明确要求
- **默认快模式**：改动 ≤200 行 → 改完只用 `get_errors` 确认无语法/类型/引用错误即结束
- **改动 >200 行** → 再做逻辑自查（流程/边界/字段与 SQL/接口与前端/约束语义）
- 静态资源改动由用户自行打包/重启
- **弹窗交互（LCMS）**：点遮罩/空白处**不关闭**；`common.js` 会自动在每个 `.modal-card` 右上角插 `<button class="m-x">×</button>`（`MutationObserver` 覆盖动态弹窗），新弹窗保持 `.modal > .modal-card` 结构即可自动带叉
- **列表页通用交互（LCMS，账号/订单/WC 已接入）**：`LcmsHBar.bind(document.querySelector('.table-wrap'))` → 屏幕底部固定横向滚动条（与表格双向同步，`.list-hbar`，仅横向溢出时显示 + `body.has-hbar` 留 22px，`MutationObserver` 自动重对齐）；`LcmsRowSelect.bind(document.querySelector('.acct-table'))` → 点行选中加深（`.selected`，`#e4e9ff` + 首列左 3px 色条，再点取消，单选）。均只影响视觉。
- 口令：**无默认值**，均从环境变量来（start.sh `export`）：`ROOM_ADMIN_KEY`（`room.admin-key`）/ `LCMS_SQL_PASSWORD`（`lcms.sql-password`）/ `XGCP_PASSWORD`（`xgcp.password`）；未配置时对应登录/接口一律拒绝（启动日志 WARN）。
- **口令 / 平台账号统一由 `start.sh` 注入**（`export ROOM_ADMIN_KEY / LCMS_SQL_PASSWORD / XGCP_PASSWORD / DXT_USERNAME / DXT_PASSWORD / FSG_USERNAME / FSG_PASSWORD / ZDS_USERNAME / ZDS_PASSWORD / BPS_USERNAME / BPS_PASSWORD`）。`application.yml` 里 4 家商城的 `username / password` **已去掉默认值**（jar 内不留真实账号）→ 缺环境变量 = 该平台登录失败，前端提示「商城平台未登录/不可用」。
  - ⚠️ 不要 `export ROOM_ADMIN_KEY=''`：空串≠未设置，`RoomController.verifyKey` 有 `!isEmpty()` 判断，置空后**管理后台永远进不去**。
  - `start.sh` 含明文口令，只放在服务器上，不要外发或提交到公开仓库。
- **多实例部署（同机跑两个 jar）**：所有路径相对**进程工作目录**（`./data/app.db`、`app.log`）→ 必须放**不同目录**；jar 可同名；端口用 `--server.port=` 覆盖；`start.sh` 顶部一行 `APP=<目录名> PORT=<端口>`，按**完整 jar 路径** `pgrep -f "$JAR"` 匹配（用短文件名会把另一个实例一起杀掉）。
- **数据库备份**：`DatabaseBackupScheduler` 每小时 **:30** 把整库备份到 `data/backup/app.db.bak-yyyyMMddHHmm`，保留 7 天（保留 24×7 份）；手动 `POST /api/lcms/sql/backup` body `{password}`；恢复必须停服务后拿备份文件覆盖 `data/app.db` 并删除 `-wal/-shm`
- **线上→本地数据同步**：`java -Dfile.encoding=UTF-8 data\SyncProdToLocal.java`（线上只读；`dxt_*_snapshot` 增量；其余先清空再全量）。**本地表比线上少列时脚本会自动 `ALTER TABLE ADD COLUMN`**（类型按首批值推断：整数 INTEGER / 小数 REAL / 其他 TEXT），补不上就跳过该列并在日志打 `! column`，不再整表失败（之前 `lcms_order has no column named arrived_retry_key` 就是这个原因）。

---

## 0.1 进行中的架构改造（重要，动手前必读）

- **多租户（公司）改造**：方案已定、**代码未开工**（2026-11-26 定稿）。
  - 目标（2026-12-11 更新）：**1 公司 = 1 套 LCMS（`/lcms/*`）+ 1 套快递入库（`/kuaidi/*`）**；**单域名** `lctrade.site`；**共享一个 `app.db` + 每张公司表加 `company` 列**；**页面/接口两级路径 `/{company}/{room}/zzz/*`、`/{company}/{room}/api/zzz/**`**；文件按 `data/{company}/{room}/` 分。
  - 详见 [`多租户改造方案.md`](./多租户改造方案.md)：表分类（全局 2 + dxt 快照 5 + 公司级 18）、唯一索引改造清单、三个安全口子（`/lcms/sql.html`、`lcms_status` 全局可改、`zzz` 公开）、身份映射缺口、定时任务写法、S1~S4 分期、迁移与回滚。
  - 已确认约束：`lcms_status` **全局不加 company**；`export_column_label` **加 company**；**一级路径 `/{room}/zzz/*` 直接下线、不做 302 兼容（老客户链接放弃）**；`room` 不再全局唯一 → `(company, short_name)`；`/{room}/kuaidi/*` 将废弃 → `/kuaidi/*`。
  - **2026-12-11 新增定稿**：①登录 = **手机号 + 密码**（手机号全局唯一、归属唯一公司，**不支持跨公司**）；账号表 `app_user` + 绑定表 `app_user_person`（一个手机号可**身兼多职** → 登录后选工作台）；账号**在人员页新建成员时创建**（手机号+密码+姓名+房间+职位）；`is_admin=1` 落地 `/{company}/lcms/` 且**全通**；密码**暂存明文**（上线前必须改 hash）。详见 [`多租户改造-红蓝对抗与最终方案.md` §22](./多租户改造-红蓝对抗与最终方案.md)（**§18 已作废**）。②刷新**按公司独立全表刷新**（每公司切 `TenantContext` + 切各自商城账号 + 会话文件分目录），不做「未过期就跳过」；③**否决**「全局共享店铺/链接」（`mall_shop`+`company_shop`）。详见 §19，工期：第 1~7 步 **15.5~17.5 天**，含 S1 安全加固 **18.5~21.5 天**（§21 汇总表）。
  - **商城可见性（§23）**：改为**公司级严格模式** —— `mall_account` 未配置即**完全不可见**（tab 不出现 + 直接输 URL 跳 `/no-mall.html?market=xxx`，5 秒后回 `/home`）；配置了但账号错→走现有「商城平台未登录/不可用」提示。**迁移必须写入 hgp 的 4 条 `mall_account`**（否则 hgp 自己也看不见）。`room.admin-key` 废弃（改「登录 + `is_admin`」），`xgcp.password` 保留但公司数 > 1 时自动停用。
  - 前置技术债：当前 `SQLiteDataSource` **无连接池 / 无 WAL / 无 busy_timeout**，改造第一步必须先补。
  - **已确认需求（未开工）**：商城账号要做成「**每公司各自配置**」的页面 —— 新表 `mall_account`（`company + market` 唯一、密码 AES-256-GCM 加密）+ 页面 `/lcms/mallacct.html` + `MallCredentialService`（DB 优先、回落 yml），约 1.9 天。详见 [`多租户改造-红蓝对抗与最终方案.md` §15](./多租户改造-红蓝对抗与最终方案.md)。
  - **安全前置 S1（2026-12-11 补充，未开工，3~4 天）**：4 个必堵口子 —— ①`/lcms/**`、`/api/lcms/**` 零鉴权（`AdminAuthFilter` 只保护 `/shangcheng/` 与 `/api/{dxt,fsg,zds,bps}/`）②SQL 台 `with/insert/create` 绕过 `ctrl_table` 权限位 ③`lcms_status` 公开可增删改 ④留证图删图路径穿越可删 `app.db`。**不做 S1，加 `company` 列等于装饰。** 详见 [`多租户改造-红蓝对抗与最终方案.md` §16](./多租户改造-红蓝对抗与最终方案.md)。

---

## 1. 模块地图

| 模块 | 包 | 页面 | 接口前缀 | 手册 |
|---|---|---|---|---|
| 生图 | `com.createpic` | `/pic/` | `/api/pic` | 11 |
| 极画 | `com.jihuapic` | `/jihua/` | `/api/design` | 12 |
| 房间/中转/地址/取号 | `com.zzz` + `com.lcms` | `/{room}/zzz/*` | `/{room}/api/zzz` | 5/6/8 |
| WC 取号 | `com.lcms` | `/{room}/zzz/wc.html` | `/{room}/api/zzz/wc` | 6.6 |
| 跟单员 | `com.lcms` | `/{room}/zzz/follower.html` | `/{room}/api/zzz/follower` | 6.7 |
| 猛中福袋 | `com.lcms.fudai` | `/{room}/zzz/fudai.html`（短链 `/1` → `/dhg/zzz/fudai.html`） | `/{room}/api/zzz/fudai` | 6.9 |
| 快递 | `com.kuaidi` | `/{room}/kuaidi/` | `/{room}/api/kuaidi` | 10 |
| 商城 | `com.shangcheng` | `/shangcheng/{m}` | `/api/{m}` | 9 |
| 乐诚 | `com.lcms` | `/lcms/*` | `/api/lcms` | 7 |

---

## 2. 不可破坏的约束（Invariants）

1. LCMS 响应统一 `{ok:true,data}` / `{ok:false,msg}`（`Resp`）。
2. `lcms_order.order_no` **唯一**；`lcms_account.account_no` **唯一**。
   - **账号编号生成规则**：`人员代号 + (该代号全局已用最大序号 + 1)`，实现见 `AccountRepository.maxSeqByCode(code)`。
     - **必须全局统计，不能按房间（user）统计**：`account_no` 是全局唯一索引，而 `release()` 只清 `user`、**保留编号**，账号会被别的房间重新取走。按 `user` 统计时旧房间「看不见」这个号，会重新算出**已经用过**的编号 → `SQLITE_CONSTRAINT_UNIQUE: lcms_account.account_no` → 编号写不进去。2026-11-30 的 528/530「有 6 单 / 5 单却没编号」就是这个原因（旧号 `maxSeqByUser` 已删除）。
     - **写入必须带重试**：`TakeNumberService.assignAccountNo` 撞唯一索引时**重新算号重试最多 3 次**，仍失败记 `error`（启动时 `backfillAccountNo` 兜底）。早期写法是 `catch` 后只 `warn` 一句，导致「有订单却没编号」长期无人发现——订单页「账号编号」列回落显示抖音号，看起来像数据被写坏。
     - **以账号实际 `user` 为准**：`assignAccountNo` 用 `findById(accountId).getUser()` 取房间，**不用**请求里的 `room`（账号可能已被别的房间取走）。
     - 编号一旦写入不覆盖（`updateAccountNoIfBlank`）；账号换房间后编号会保留原前缀，属已知现象（不影响唯一性，只是显示上「串房间」，如 `C15` 出现在 cxd 房间）。
3. `lcms_account.user` = 房间名，**取号时只写一次**。主动搜索使用账号（`/take-number/account/use`）同样是条件写入（仅 `user` 为空时），并清空 `available/原因/截图` 回到待判定；切换时本房间其他**待判定**账号 `user` 置空释放回池（同房间只允许一个当前号）。**例外：已录过单的账号（`lcms_order.account_id` 有记录）不释放**——只补 `available='1'` 并保留 `user`，否则跟单页（按 `a.user = 下单员简称` 过滤）会看不到这些订单。
   - **自动取号（`POST /{room}/api/zzz/take-number/take`）只分配「待判定」账号**：`AccountRepository.takeFirstFree` 的条件是 `user` 为空 **且** `available` 为空/null，按 `id` 升序逐个「带条件 UPDATE」抢占，返回分配到的那条 id；`TakeNumberService.take` 直接用它 `findById`，**不再用 `findCurrent` 兜底**。原因：`available` 已判定（`0` 没券/封存、`1` 可用）的账号被分配后进不了 `findCurrent` 的「待判定」分支，会兜底返回『房间里 id 最大的旧账号』→ 表现为「提示取号成功但页面还是上一个账号」，同时账号被静默消耗。
   - **取号页 3 个写接口必须带 `accountId` 并校验**（`saveDouyinNo` / `markUnavailable` / `save`，body 里加 `accountId`）：后端 `TakeNumberService.requireAccount(room, accountId)` 要求 `accountId == findCurrent(room).id`，**不一致或缺参直接拒**（「页面已过期（当前账号已变更），请刷新后重试」）。原因：页面停留过久、或在另一个标签页/别人那里换了号，前端会拿旧页面提交 → 把抖音号 / 订单 / 可用性判定写到**另一个账号**上（2026-11-26 C15 错录事故：386 的抖音号被填到 334，3 单错挂）。只读的 `preview` / `current` / `take` / `account/use` 不校验（后两个本身会改变当前账号，前端随后 `load()`）。前端收到该提示会自动 `load()` 刷新。
   - **暂时封存**（账号管理页列表「封存」按钮，接口 `POST /api/lcms/account/{seal,unseal}?id=`）：封存 = `available='0'` + `unavailable_reason='暂时封存'` + `user='SystemAdmin'`（常量 `AccountRepository.SEALED_USER`）。靠 `user` 非空让账号**自动离开空闲池**（`takeFirstFree`/`searchFree` 只认 user 为空），`backfillAccountNo` 也会因 `available='0'` 跳过。解封 = `available/unavailable_reason/unavailable_image=NULL` + `user=NULL`（回到刚导入的样子，重新进池），可反复。**有编号（取过号）或有订单的账号禁止封存**（`AccountController.seal` 用 `accountNo` 非空 + `hasOrders()` 双重校验）：`user` 一改，跟单页（按 `user=下单员` 过滤）就看不到它的订单。前端：封存行整行 `opacity:.55`、编号前加 🔒、可用性列显示「已封存」；按钮只在「未封存且无编号」时出「封存」，「已封存」时出「解封」。
4. `available`：`1`=可用、`0`=不可用、空=待判定（**只有空/null 才会被自动取号分配**）。历史数据可能存中文 `是/否/可用/不可用`，写入前一律过 `Account.normAvailable()`（空→null、是→1、否→0）；账号管理页下拉回填用前端 `normAvail()`，否则中文值会让下拉停在「请选择」把 `available` 写坏。
5. 房间号 `[A-Za-z0-9]{1,32}`；房间不存在 → `404 {"error":"地址不存在: xxx"}`。
6. 订单号后端校验 `^\d{10,21}$`。
7. 「已跟单」判定：DXT/FSG `status ∈ {1,4}`；ZDS `bind_status == 2`。**FSG 例外**：退款不改 `status`（仍 1/4），退款后 `flowPoint` 变「退款」、`afterSalesStatus` 非「1」、`totalPayAmount` 归 0 —— `ReportService.fsgFollowing()` 已把前两个信号判为「已退款」（供退款反查置「被退款」）。
   - **平台未登录/查询异常时不再静默当「直下商品」**：`ReportService.report()` 内部走 `reportChecked()`，若查不到且有平台不可用（DXT/FSG/ZDS）→ **抛异常**，前端直接提示「商城平台未登录/不可用：DXT；无法确认订单是否已跟单，请先到商城页登录后重试」。**不做自动重登、不做自动巡检**（客户看到提示人工登录即可）；`reportChecked()` 返回 `{record, unavailable[]}` 供需要自行处理的调用方使用。
     - **但单号格式类业务错误不算「不可用」**（`isOrderFormatIssue()`）：异常消息含「订单号格式 / 订单号不正确 / 订单号非法 / 为空」→ 视为**该平台无此单**，不记 `unavailable`、不拦保存（否则会误报成未登录）。FSG 实际只接受 **19 位**纯数字（传 17 位报 `fsg返回错误[500]: 订单号格式错误`）。
8. SQL：一次一条；UPDATE/DELETE 受 `ctrl_table`；`drop/alter/attach/detach/vacuum/reindex` 禁止。
9. 文件：`Paths.get(name).getFileName()` + 目录归属校验。
10. 对外店铺只返回 `shopName/shareLink/logo/initial/market`，不泄露上游；`expireTime` 已过期的不返回（空/无法解析则保留）；响应另有 `enabled` / `brandSummary`（房间开关 `showBrandSummary`，默认 false）。
11. 管理鉴权：`room.admin-key`（房间/地址）、`/api/admin/login` Session（商城）、`lcms.sql-password`（SQL）。
12. 报单写库：已跟单 → `order_record` + `lcms_order`（状态「已跟单」，带 `pay_amount / rebate_amount / rebate_rate`）；跟单失败 → 只写 `lcms_order`，状态由前端下拉框给出（默认 `直下商品`，可改 `商城下单`），`product` 必填，**金额三字段保持空**；后端缺 status/product 即报错。金额补算：`OrderRecordRepository.upsert` 前若 `commission` 空/0 且 `payAmount>0 & commissionRate>0` → `实付×率/100` 四舍五入 2 位（不覆盖已有值）。历史数据由 `LcmsSchema.backfillAmounts()` **启动时跑一次** + `AmountBackfillScheduler` **每 5 分钟跑一次**（幂等、只补空值、不覆盖已有值；`lcms_order` 三字段按订单号从 `order_record` 回填，**且只补状态=「已跟单」的订单**——直下商品 / 商城下单 / 商城跟单失败本来就没有返利数据；**并且逐字段要求「目标为空 且 源非空」才更新**，源本身为空（如 FSG 单没匹配到店铺 → 无佣金率/佣金）直接跳过，否则会每 5 分钟重复写同一批空值、日志恒定「补 N 行」），无需手工 SQL。
13. `lcms_wc_account` 与 `lcms_account` **完全独立**；WC 不写任何订单/报单。
14. `lcms_wc_account.user` = 房间名（取号只写一次）；`available` 1/0/空 语义同上；`account_no` 唯一，仅 `available=1` 保存时写入 = **人员代号 + 该代号全局已用最大序号 + 1**（与 LCMS 同口径，见 `WcAccountRepository.maxSeqByCode`；**2026-12-04 由「该房间有效数 + 1」改来**，原 COUNT 写法会回退撞唯一索引）。LCMS 保存校验：**微信号可空**（填了才查重），微信号/微信密码/A16/手机号/验证码 5 个字段中至少 2 个「去空白后 ≥10 字符」的有效值；导入仍要求微信号必填且唯一。
15. 跟单员页：房间开关 `showFollower` **且** 人员 `position=跟单员`；数据范围 = relations 里的下单员 → `lcms_account.user`（**下单员下拉首项「全部」value=`0` 且默认选中**；`/follower/orders` 的 `personId<=0` = 名下全部下单员，>0 仍校验必须是自己下属）；只能改 `is_refunded`（仅允许 1）/ `express_no`+`express_time`+`express_address` / `no_express_reason`+`no_express_time` / `address_changed`+`address_change_result`+`no_change_address_reason` / `arrived`+`pickup_code`+`arrived_remark`+`arrived_image`+`arrived_check_time`（Tab③）+ 自动写 `follower`，**不能改 status**；`is_refunded` 三态（NULL 未填 / 0 不退款 / 1 已退款），状态按 `lcms_status.name` 匹配不写死 id。
    - Tab③ 待办 = 有单号 + 已填 `address_changed` + `scan_express_no` 空 + `arrived` 不是「是」+ 时间（**读配置表 `lcms_follower_delay`，启动时由 `FollowerDelayConfig` 加载一次**：`track_first` 首次=填完单号/下单后 24h；`track_retry` 选过未到货后按 `arrived_check_time` 计 8h）。三个 Tab 的小时数都在 `/lcms/delay.html`（导航「时间配置」，状态与 SQL 之间）编辑，改完**需重启**。
    - Tab② 待办 = 状态 ∈ {已跟单, 直下商品} 且（① 无 `express_no` 且距 `COALESCE(no_express_time, order_time)` 超 `address_first`；或 ② 有 `express_no`、`address_changed` 空、**且 `scan_express_no` 空**）。②里的入库判断是 2026-11 加的：异常快递自动匹配入库（写 `scan_express_no`+`picked_up`）的订单，跟单员从没填过 `address_changed`，不排除就会永远留在 Tab② 做无用功。**Tab① 需退款不看是否入库**（钱的事与货到没到无关）。
    - **Tab② 填快递单号前端提醒**：`m_expressNo` 长度 **≥ 18** 时点「保存」先 `alert('快递单号可能不正确…')` 并 `return`（不提交），同一个值再点一次才真正 `POST /express`（变量 `expressWarnedNo`，开/关弹窗时重置）。**纯前端**，后端 `saveExpress` 只校验非空、无长度上限。「修改快递单号」弹窗（`expressChange`）同样规则，变量 `expressChangeWarnedNo`。
    - `arrivedType`：`yes_code`（到货有码，取件码必填）/ `yes_nocode`（到货无码）/ `no_delivering`（未到货·派送中 → `track_retry` 默认 **8 小时**后重现）/ `no_nextday`（未到货·隔日达 → `track_retry_nextday` 默认 **24 小时**）/ `no_48h`（未到货 → `track_retry_48h` 默认 **48 小时**）/ `addr_fail`（改地址失败，逻辑与 `no_delivering` 完全一致，仅文案不同）/ `refund`（**需退款 → 转入 Tab①**）。旧值 `no` 等同 `no_delivering`。写库方式：`arrived_check_time = now + (目标小时 - track_retry)`（`retryCheckTime()`），所以改配置后三档会自动跟着变。备注 `arrived_remark` 与图片 `arrived_image` 均选填（图片先 `POST /api/lcms/upload` 拿文件名）。确认到货会清空 `arrived_check_time`。
    - **Tab③ 取件码前端提醒**：选 `yes_code` 时若取件码**不包含「益乐」**，点「保存」先 `alert('地址可能错误…')` 并 `return`，同单同码再点一次才提交（变量 `arrivedCodeWarned`，成功后重置）。**纯前端**，后端只校验非空。三档未到货 `arrived` **都写「否」**，只靠 `arrived_check_time` 偏移区分（`PENDING_TRACK` 条件是 `arrived_check_time <= now - track_retry`，所以写未来时间＝延后提醒；`arrived_check_time` 因此**可能存未来时间**，但重新回到 Tab 时它已必然变为过去时间（≥ 8 小时前），卡片「上次确认」可直接展示；下拉回显统一「请选择」）。
    - **改快递单号（客服填错 / 商家换单，Tab②③ 卡片「修改」）**：`POST /{room}/api/zzz/follower/express-change` `{orderId, expressNo, reason?}` → `OrderRepository.changeExpressNo()` **只写 `express_no`（+ `follower`）**，不动 `express_time`（不重新计时）、不动 `arrived` / `pickup_code` / `arrived_check_time`、不动 `status` / `address_changed` → **单据留在原 Tab、状态不变**（2026-11 改：旧版重置时间会让单子从 Tab③ 消失 24h，清空到货字段会抹掉已确认状态）。校验：6~40 位、仅 `A-Za-z0-9-`、不能与原号相同、`scan_express_no` 非空（已入库）拒绝。历史写在 **`lcms_order_express_history(order_id, old_no, new_no, reason, follower, created_at)`**（`LcmsSchema` 幂等建表）+ `express_log` 记一条「修改快递单号」；卡片「历史 N」→ `GET /{room}/api/zzz/follower/express-history?orderId=`。Tab② 首次填单号也补记「填写快递单号」流水。**库管扫码按 `express_no` 匹配 → 换号后必须扫新号**。
    - **人工申请退款（Tab②「没有快递单号」选「需退款」/ Tab③「是否到货」选「需退款」）**：把 `lcms_order.status` 置为「被退款」并写 `refund_requested_at`=now（**审计时间**），订单随即进入 Tab①；不动 `is_refunded` / 快递 / 到货字段。与 `RefundCheckService` 自动反查**写成同一结果**，区分方式：
      - **人工申请** = `refund_requested_at` 有值
      - **系统反查发现** = 联表 `order_record.refundDetected = 1`（该表只覆盖「已跟单」，实测 65/65 全有快照；直下商品/商城单无快照，但系统反查本来就只查「已跟单」，故可区分）
    - **撤销**（Tab①「撤销申请」）：仅当 `refund_requested_at` 有值 **且** `refundDetected <> 1` **且** `is_refunded <> 1`；恢复状态按 `follow_system` 反推 —— 非空 →「已跟单」，空 →「直下商品」（Tab②/③ 只收这两种状态，而「已跟单」必然写 follow_system），并清空 `refund_requested_at`。系统反查判定的单不可撤销。
    - **退款备注必填**：`/refund`（已退款）、`/refund-to-direct`（无需退款）、`/refund-request`（申请退款）三种动作都必须带 `remark`（≤500 字），否则后端报「退款备注必填」；写入 `lcms_order.refund_remark` 并记流水。Tab① 卡片改为**页面内填写**（下拉 + 备注输入 + 保存按钮，不弹窗）；已确认退款（`is_refunded=1`）的单不再显示填写区；`/refund-cancel` 撤销时清空 `refund_remark`。
    - **Tab① 下拉按来源裁剪**：`refund_requested_at` 有值（来自 Tab②/③ 的人工申请）或 `refundDetected=1`（系统反查）时，**不提供「无需退款（转需改地址）」**，只留「已退款」；前者靠「撤销申请」退回原 Tab，后者系统已判定。卡片上显示「申请来源：来自『需改地址/需要跟踪』Tab」+ 申请时间（来源为推导，见上一条）。只有既非人工申请、也非系统发现的单（如「商城跟单失败」）才显示「无需退款」流转项。
    - **无需退款 → 流转 Tab②**（Tab① 弹窗下拉第三项「无需退款（转需改地址）」）：`status` 改「直下商品」、`is_refunded=0`（不退款）、`refund_requested_at` 清空（**流转后不可撤销**）、**`follow_system` 保持原值**（商城跟单失败类本来为空；原「已跟单」保留原平台），原状态/原跟单系统写入 `lcms_order_express_log`。流转后靠 Tab② 原有门槛（`status IN (已跟单,直下商品)` + 无单号且超 4h）立刻进入「需改地址」；填快递单号会写 `express_time`，**再 4 小时后**按原有规则进 Tab③「需要跟踪」。商城回查（只查`商城下单`）与退款反查（只查`已跟单`）都不会再改它。
    - **需改地址 Tab 的「小区地址」**：账号卡片「账号编号」**同一行右侧**放「小区地址」链接按钮，**每点一次取一条新的随机小区地址并复制**（前端 `copyRandomCommunity()` → `GET /{room}/api/zzz/follower/community-address` → `FollowerService.randomCommunityAddress()` → `TakeAddressService.randomCommunityAddress()`，复用 `copyText`）。返回**完整整行地址**（与 `take_address` 第三段同格式，如 `姓名:迪 电话:19883177569 地址:浙江省杭州市西湖区丰潭路益乐新村北三区5栋2楼302`）。**纯随机调用：不落库、不读账号、不跟账号走**。
    - **需改地址 Tab 也能改快递单号**（2026-11）：快递单号旁显示「修改 / 历史 N」，`openExpressChange(orderId, 'address')` 复用同一个改单号弹窗与 `POST /follower/express-change`；不动 `address_changed` → 单子仍留在本 Tab；弹窗提示语按 `editing.fromTab` 区分。
16. **退款反查**（`RefundCheckService` + `RefundCheckScheduler`）：范围 = `lcms_order.status` 为「已跟单」+ **还没入库**（`scan_express_no` 为空；`express_no` 可有可无，关键是未扫码入库）+ 下单时间在窗口内（时间取 `order_record.orderCreateTime` → `lcms_order.order_time` → `order_record.reportTime`，都解析不出则不查）；**不看 `arrived` 是否到货**。**两档频率**：下单 0~24h 每小时、>24h 每 4h（**无 72h 上限**，`RefundCheckService.AGING_TO_HOURS = Integer.MAX_VALUE`），均启动 1 分钟后先跑一次；间隔可用 `lcms.refund-check.{initial-delay-ms,recent-delay-ms,aging-delay-ms}` 覆盖。按 `follow_system` 反查平台（`ReportService.stillFollowing`，只读查询，不会重新报单；**FSG 退款不改 `status`**，判据见第 7 条：`flowPoint` 含「退款/退货」或 `afterSalesStatus` 非空且 ≠「1」→ 判为已退款）；**不再跟单或查不到该单** → `lcms_order.status` = 「被退款」的 `lcms_status.id`（当前 3）+ `order_record.refundDetected=1`、`refundDetectedAt`=发现时间；**不改** `order_record.statusText`（平台字段）也不改 `isRefunded`（人工字段，跟单员 Tab① 仍作为待办）。接口异常/无 token **不判定**，下轮再查。
17. **商城下单回查**（`MallOrderFollowService` + `MallOrderFollowScheduler`）：`lcms_order.status` = 「商城下单」时，**下单 24 小时内每 30 分钟**（启动 1 分钟后一次）拿订单号去三平台 `reportService.report()` 重查；查到 → `order_record.upsert` + 状态改「已跟单」，并回填 `follow_system / product / pay_amount / rebate_amount / rebate_rate`；满 24 小时仍查不到 → 状态改「商城跟单失败」（以 `lcms_order.order_time` 计时）。
18. **DXT 返利快照**（`com.rebate.dxt` 独立模块，不涉 FSG/ZDS）：每天 04:00 + 手动 `POST /api/rebate/dxt/snapshot?password=`（密码同 `lcms.sql-password`）全量抓 `/catalog/items`（**单页上限 50**，约 112 次请求 / 30 秒）→ 写 `dxt_item_snapshot`（含 `rank_no`）+ `dxt_brand_snapshot`（均值/中位数只统 `rate>0`）+ `dxt_category_snapshot` + `dxt_snapshot_log`；同日重跑先删后插（幂等）；**只读上游**；暂不做历史清理。抓完重建 `dxt_shop_brand_map`：用 `shop.shopName` 三级匹配快照 `shop_name`（完全相同 → 去末尾“直播间” → 双向包含），命中多个品牌取商品数最多的；页面 `/lcms/rebate.html`。
19. **库管入库**（`WarehouseController` + `WarehouseService` + `MissExpressScheduler`）：房间开关 `showWarehouse`（默认关）**且** 房间 `position=库管` 才可访问；扫码 10~40 位快递单号匹配 `lcms_order.express_no`（未入库的）→ 命中写 `scan_express_no` + `picked_up`=是，记「取件入库」流水（`markScanned` 幂等：已入库的不重复写/不重复记流水）；已入库/已录漏单 → 提示；未匹配 → 记 `lcms_miss_express`（快递单号唯一）。**需入库 Tab 搜索行第三个按钮「复制 N 单」**（`#copyNosBtn`，N = 当前过滤结果数，去重后每行一个写剪贴板，`copyVisibleNos()`，0 单置灰）。**需入库卡片的快递单号行**在有改号记录时显示「历史 N」（`listInboundPending` 带 `express_history_count`）→ `GET /{room}/api/zzz/warehouse/express-history?orderId=` 只读弹窗（同 `lcms_order_express_history`）。**漏单自动入库**：`MissExpressScheduler` **心跳式**（启动 5 分钟后开始、之后每分钟 tick，只有「距上次真正匹配 ≥ 配置 `lcms_follower_delay.miss_match` 小时」才执行，默认 1h、下限 1h）调 `WarehouseService.matchMissExpress()`，把漏单表里 `updated_at` 为空的单号去 `lcms_order.express_no` 匹配，**一旦匹配上就按人工扫码入库同样处理**（写 `scan_express_no` + `picked_up`=是 + 记流水，操作人记「系统-漏单匹配」），再把该漏单 `updated_at` 设为入库时间。**需入库卡片右上角的账号编号可点**（`.badge-btn`）→ 弹窗显示该账号后台信息（账号编号/抖音号/手机号/邮箱/密码/验证码链接/登陆方式，空值不显示，点值即复制；关闭按钮在弹窗右上角，另支持点遮罩/Esc），数据走 `GET /{room}/api/zzz/warehouse/account-info?accountNo=` → `WarehouseService.accountInfo()` → `AccountRepository.findByAccountNo()`，返回 `{ok:true,data:{found,...}}`（未找到 `found=false`）；「获取验证码」复用 `GET /{room}/api/zzz/verify-link?url=`。整条链路**只读不写库**，鉴权同 `pending`（房间存在 + `service.enabled`）。
    - **入库写字段**：命中写 `lcms_order` 的 `scan_express_no` + `picked_up='是'` + `scan_image`（有图时）+ **`scan_express_no_time`=now**，并记一条「取件入库」流水；**重复入库**（同单号再扫）返回 `already=true`，**只刷新 `scan_express_no_time`**（`OrderRepository.touchScanExpressNoTime`，单号/图片不动，重复图后端删掉）；老库启动时 `LcmsSchema.backfillScanTime()` 从流水表 `MIN(created_at)` 回填。
    - **Tab② 扫码入口**：已接入通用组件（`/scan/scan.js`）——三个按钮（左→右）`🖼️ 选图`（`Scan.pickImage`，不带 capture）、`📷 拍照`（**`Scan.shoot`**：页面内取景 + 打开自动拍一张，与实时扫共用同一路流，关闭后保温 10 秒）、`🎥 实时扫`（`Scan.open({captureFrame:true})` 截当前帧，打开前先 `blur()` 收键盘，右上角有手电按钮，切后台自动关，**关闭后摄像头保温 10 秒、再开秒开**，`Scan.warm()` 可静默预热）；前端统一 `Scan.compress(file, 1920, 0.8)` 压成 JPEG 后 `POST /{room}/api/zzz/warehouse/scan-image`（multipart：`code` + `file`），后端存 `data/lcms/uploads/{uuid}.jpg` 并写 **`lcms_order.scan_image`**（该次命中的**所有**订单都写同一文件名）。**未匹配时图片不删**，文件名返回给前端，补产品提交 `/confirm` 时带 `image` 写入 **`lcms_miss_express.image`**，漏单自动匹配入库（`matchMissExpress`）时再回填到订单 `scan_image`；已入库/已录漏单则删图。无图时仍走原 JSON `/scan`（可带 `image` 文件名）。**声音反馈**：`Scan.sound('ok'|'dup'|'err')`（WebAudio 合成 + 震动，无音频文件/无网络 IO）——`ok` 660/880/1176 三短音 + 短震；`dup` 同一三短音 + **两下短震**；`err` 420→150Hz 颤音下滑 + 长震；请求异常/漏单保存不发声。**扫码后刷新** `loadPending()` 已防抖（600ms，连续扫只刷一次）。
    - **扫码页预载**：进入 Tab② 会先拉 `/pending` 建 `pendingSet`（单号大写归一化），扫到已知单号**本地立即 +1、并从缓存列表/Tab 计数里减 1**（乐观更新），随后请求后台校验；`unmatched/already/missed/异常` 会回滚计数并重新拉取。计数器「本次已入库 N 单」按单号 +1。
20. **BPS 商城（第 4 平台）**（`com/shangcheng/bps`）：**选品 + 报单 + 口令刷新**（退款反查未接）；口令刷新由 `ShopRefreshService.refreshBps()` 每 2 小时按完整直播间名重查（2026-12-11 补，此前完全没刷新）。**报单没有独立页面/接口**，与 DXT/FSG/ZDS 同链路：`ReportService.report()` → `submitBps()`（`POST mall/bdOrderReport/addOrderReportWeb`，body `{qdAccountId,thirdOrderSnList}`，`qdAccountId` 取 `BpsAuthService.currentUserId()`）+ `queryBps()`（`POST mall/bdOrderReport/queryOrderSimpleByOrderSnList`，`reportStatus==1` 算已跟单，毫秒时间转字符串，店铺名/佣金按 `shareLink` 回填本地 shop）；`BpsAuthService.currentToken()` 无 token 时会自动登录。API `https://api.bpshe.com/`，`POST account/account/login`（`loginType=password`，**无验证码**，账号来自 `bps.username/password` 配置）→ 头 `Authorization: <auth>`（**无 Bearer**）+ `UserId` + `AppId: vh` + `osType: h5`；选品 `GET mall/klLiveRoomProduct/queryKlLiveRoomProductQdH5Page?current=&pageSize=`（**`size` 无效、`pageSize` 上限 50**，`total` 是商品数非店铺数，按 `liveRoomName` 去重）；搜索只能 `brandName`/`liveRoomName` **精确**匹配，模糊匹配靠拉前 4 页本地过滤；映射 `shopName=liveRoomName`、`shareLink=miniapp`、`expireTime=validEndTime`、**`commissionRate=0`（上游为 null，页面固定显示 0%）**、`logo=`**用户手选**（**绝不自动用上游 brandName 建品牌**）。入口：`lcms/roomctrl.html` 的 `MALLS` + `/shangcheng/bps`（`BpsWebConfig`）+ `zzz/merchant.html` 第 4 个 tab。详见 `BPS接口文档.md`。
21. **选品后台 `/xgcp.html`**（`com/xgcp/XgcpAuthController`）：独立口令 `xgcp.password`（**无默认值，由环境变量 `XGCP_PASSWORD` 提供**）→ Session 标记 `XGCP_OK`；页面**只有**「商城管理（仅 BPS，iframe 内嵌 `/shangcheng/bps`，无商城列表/返回）」和「地址库管理」（无房间管理、无口令输入）。`AdminAuthFilter` 对 `XGCP_OK` 只放行 `/api/bps/**` 与 `/shangcheng/bps`；`AddressController` 的增删查在 `XGCP_OK` 会话下免 `key`。
22. **商城分平台显隐**：房间设置除总开关 `showMerchant` 外，新增 4 个房间级开关 `showDxt / showFsg / showZds / showBps`（**默认全 false 不显示**，需在 `lcms/roomctrl.html` 里逐个勾选，`RoomStore.showMall(room, market)` 仅 `true` 才可见）。`/api/zzz/shops` 会**过滤掉关闭商城的店铺**并返回 `malls` 开关表；`zzz/merchant.html` 据此隐藏 tab（并自动切到第一个可见商城）；`lcms/roomctrl.html` 房间行末尾多了 4 个勾选框（标签就是 DXT/FSG/ZDS/BPS）。
23. **导出可选字段**（`ExportMetaService` + `ExportController`）：`GET /api/lcms/export/columns?table=` 用 `PRAGMA table_info` 返字段 + `export_column_label` 里的中文名（缺失回退字段名），表名走**白名单**（8 张表）；**三个导出接口都支持** `columns:[]`（不传=全部字段）：`POST /api/lcms/account/export`、`/api/lcms/order/export`、`/api/lcms/wc/export`，列顺序按**表结构顺序**，字段经 `sanitizeColumns` 过滤；表头一律用中文名。前端统一用 `common.js` 的 `pickExportColumns(table)`（返回 `Promise<string[]|null>`，默认全选 + `localStorage` 记住上次，单列只显示中文名），`account.html` / `order.html` / `wc.html` 均复用它，再把 `{...filters, columns}` POST 给后端。
24. **后台补单（账号页「＋ 新增订单」）**（`OrderAppendController` + `OrderAppendService`）：**只追加不覆盖** —— 绝不 `deleteByAccountId`、绝不 `update` 既有订单，**也不写 `lcms_account`**（不 `markAvailable` / `assignAccountNo` / `updateDouyinNo`）。报单判定与字段口径同取号页：`ReportService.report()` → 跟单成功写 `order_record.upsert` + `lcms_order.insert`（`已跟单` + `follow_system` + `product` + 金额三字段）；跟单失败必须 `status ∈ {直下商品, 商城下单}` 且 `product` 必填，金额三字段留空；`is_refunded` **一律不写**（NULL=未填，留给跟单员待办）。执行分两阶段：先对全部单号预查（不落库）→ 全部通过后在 `TransactionTemplate` 里统一 INSERT，任一失败整批不写。下单员默认值 = 该账号历史 `lcms_order.payer` 出现次数最多者（无则 `hgp`）；付款人 `self`→下单员、其他→`hgp`。前端点「＋」只预查当前那一行，已预查结果保留不重查。**注意：取号页 `TakeNumberService.save` 对已可用账号是「先删光旧单再重报」的覆盖语义（假提交），不要拿来复用。**
25. **取号地址 / 下单地址**（`TakeAddressService`）：绑定 **`lcms_account.take_address`** + **`lcms_account.addr_codes`**（2026-11 配置化）。
    - **格式 = N 段**：`段1||||段2||||…`，段数 = `lcms_addr_slot` 里**启用**的按钮数，顺序固定：**随机地址 1..N → 飞区 → 飞区详细 → 附近地址 → 小区地址**（`sort_no` 10/20/30 / 800 / 810 / 820 / 830）。
    - **段编号** `addr_codes`：与段**同序同长度**，如 `rand1,rand2,rand3,fq,fd,nearby,community`；**两列必须在同一条 UPDATE 里写**（`AccountRepository.fillTakeAddressAndCodes`，带 `WHERE take_address 为空`）。
    - **空段跳过**：某段生成结果为空 → 不落库、编号也不占位（避免 `||||` 空段错位）。
    - **配置页** `/lcms/roomctrl.html` 第 4 个 Tab「地址配置（取号）」（`#addrCfgView`；`addr.html` 仅重定向到 `?tab=cfg`）+ `AddrSlotController`（`GET /api/lcms/addr-slot/list|preview`、`POST /api/lcms/addr-slot/save`）；`rule` 是各类按钮的规则 JSON：
      - `randN`：`{"rule":"hz|nation|lib"}`（杭州随机区+详细 / 全国随机 / 地址库随机）
      - `fq` 飞区：`{"name","phone","province","city"}` → `收货人:X 电话:Y 地址:{省}{市}{随机区县} 详细地址:`（直辖市省=市不重复）；区县从 `regions()` 取
      - `fd` 飞区详细：`{"prefix","areaMax","buildingMax","floorMax","roomMax","code"}` → 前缀 + `1-N区/幢/楼/号` + 暗号
      - `nearby`：`{}` → `randomFromLibrary()`
      - `community` 小区地址：`{"name","phone","region","detail","areaMax","buildingMax","floorMax","roomMax","code"}` → `姓名:X 电话:Y 地址:{地区}{详细}{区}{幢}{楼}{号} 暗号`
      - **暗号只输出值**（不加「暗号:」）；数字段 0 = 不生成该段。
    - **老数据兼容**：`addr_codes` 为空 → 按老 3 段解析（第 1 段按 `详细地址:` 切成「随机区 / 详细地址」+ 附近 + 小区 = 4 格）；配置改动**只影响之后新生成的账号**，无「重置地址」入口。
    - **随机地址个数**：只控制**以后新生成**地址时拼几段（个数 = `enabled=1` 的 `randN` 个数，`AddrSlotRepository.countEnabledRandoms()`）；已生成账号照旧按 `addr_codes` 快照出按钮，**有几个算几个**。保存时个数改小 → `disableRandomsBeyond(N)` 把 `rand(N+1)…` 置 `enabled=0`（**不删行**）；启动种子**仅当表为空**才写默认 7 个按钮（旧的逐条 `INSERT OR IGNORE` 会把删掉的 `rand2/rand3` 用默认 `hz` 规则补回来，造成「3 个随机地址里 2 个其实是杭州」）。配置页发现各 `randN` 规则不一致会在①卡片下红字提示，保存一次即统一。
    - **页面**：取号页 `toAccountMap` 返回 `addrSlots:[{code,label,text}]`（老数据也转成 4 个 slot），`take-number.html` 按数组渲染（`addr-row` 用 `auto-fit` 自动换行）；**标签由后端给，前端不再自己算**。
    - **跟单页「小区地址」**：`GET /{room}/api/zzz/follower/community-address?accountId=` → `FollowerService.communityAddress(accountId)` → `TakeAddressService.communityOf(a)`（按 codes 找 `community`；老数据取第 3 段；部分账号没有该段/未传 id → 回退现随机）。
    - **下单快照**：`lcms_order.order_address` + `lcms_order.addr_codes` 一起写入（`OrderRepository.insert`）；`update()` **不写**这两列；改单备份/还原已纳入 `RebillRepository.ORDER_COLS`。
    - 旧的单段生成器（`randomDistrictFullAddress` / `randomDetailAddress` / `randomCommunityAddress` / `randomNationwide`）**代码保留**，供 `rand*` 默认规则和 fallback 使用。
    - 旧数据：`take_address` 非空一律不覆盖（不改写、不补段）。
    - **默认随机规则（`rand*` 的 rule=hz）= 随机区 + 详细地址**：`randomDistrictFullAddress()` = `randomDistrictAddress()` + `randomDetailAddress()`
      - 随机区：`hangzhouDistricts()`（`china-regions.txt` 的 `浙江省→杭州市` 中**只留「区」结尾**，排除桐庐县/淳安县/建德市；兜底 10 区）+ `randomName()` + `AddressText.randomPhone()`
      - 详细地址：`randomDetailAddress()` → `杭州市 西湖区 丰潭路 西斗门 湖畔莲花港家园{N:1-18}幢{N:1-6}楼`
      - 旧**全国随机地址** `randomNationwide()`（内置行政区划 + 港澳台/西部排除 + 路名/小区名池 + 百家姓）保留，供 `rule=nation` 使用
    - **附近地址文本规范**：`AddressRepository.findRandom()` + `com.database.address.AddressText.render()` = 地址原文 + 空格 + `电话:随机号`（**单行，不用换行** —— 多行粘到单行输入框会丢电话，导出 Excel 会变单元格内多行）。**不要外层再包 `姓名:迪 电话:xxx 地址:`**。
    - **小区地址回退**：`TakeAddressService.randomCommunityAddress()` 仍保留（配置里没有 `community` 段时，跟单页「小区地址」按钮回退用）。
    - **生成时机**：`TakeNumberService.current / take / useAccount / save`、`OrderAppendService.append`、`RebillService.save` 都调 `ensure()`，**为空才生成并写库**，非空原样复用 → 刷新、切回同一账号、修改重存都**不会变**；换到别的账号则用那个账号自己的地址。
    - **改单重报例外（2026-11）**：`RebillService.save()` 优先用备份行（`lcms_order_delete` 同 `deleted_at` 批次）里**同一单号**的 `order_address`；没有才 `takeAddressService.ensure(account)`；`order_time` 同单号用原值、换号重报用该批次**最早**下单时间（避免被补成 now 导致跟单时间门槛重新计时）。
    - 页面：`take-number.html` 的 `accountCard()` 在「账号编号」下方固定**一行四格均分**（`.addr-row` grid ✓ 4 列）：**随机区 / 详细地址 / 附近地址 / 小区地址**；**只显示标签、不显示地址内容**，**点一下即复制该格内容**（复用 `copyText`，同「复制链接」）。取数方式由 `ADDR_SOURCES` 定义：前两格 `{part:'random'|'detail'}`（用 `splitFirstSeg()` 把落库第 1 段按 `详细地址:` 切开）、后两格 `{seg:1|2}` 用账号 `orderAddress` 分段；**全部读落库内容，不再调那两套现取接口**（接口保留备用）。
    - 地址内容**不做任何校验/过滤**；地址库为空时对应段留空，不影响保存。
26. **猛中福袋**（`com.lcms.fudai`，独立表 `lcms_fudai_order`，**不报单/不跟单/不参与退款反查**）：页面 `/{room}/zzz/fudai.html`，房间开关 `showFudai`（默认 false），导航 `🎁 猛中福袋`。
    - 字段：`id / phone_no / order_no(唯一) / express_no(唯一) / product / pickup_code / order_address / order_time / is_rebate`。
    - 下单 Tab 3 行：手机编号 + 随机地址（🎲 点击复制，每次现取）+ 下单地址（点击复制，按房间缓存）；产品 + 是否为返利（默认否）；订单号。产品固定 6 项：韩束 / Foyes鱼油 / 赛霸鱼油 / 花间颂 / 兰芝唇膜(莓果味) / **其他**（即 `FudaiService.PRODUCTS`，后端校验必须命中）。
    - `FudaiService.getFuDaiAddress()` 拼法：收货人（百家姓前 50 随机 1 字）+ `地址:{5 个基础地址随机 1 个}` + `{1-10 幢}{1-4 楼}` + `驿即站可, 不送门上` + 手机号（复用 `AddressText.randomPhone()`），单行输出。例：`收货人:赵 地址:浙江省杭州市西湖区 文一西路360号 香樟公寓 7幢3楼 驿即站可, 不送门上 电话:13612345678`。
    - **地址稳定性（重要）**：页面拿地址走 `currentAddress(room)` —— 按房间缓存 `pendingAddress`（`Map<room,address>`）：没有就生成一份放进去，有就原样返回，**所以刷新多少次都不变**；保存时订单地址 = 这个缓存值（保证和下单员点「复制」拿到的完全一致），**保存成功后清空缓存**，下次进页重新生成。服务重启导致缓存丢失时，保存会兜底现生成并打 warn。
    - **「随机地址」独立池**（2026-11）：`FudaiRandomAddress`（`com.lcms.fudai`）—— 现用 **`SHOP_ADDRESSES`（68 条，真实门店）** + `randomShop()`/`shopSize()`，格式 `姓名:X 地址:<省市区+详细地址> <店名> 放店里 电话:<11位手机号>`；接口 `GET /{room}/api/zzz/fudai/random-address` → `{address,count}`，**每次调用重新随机一条**。**不读写库**，不影响 `currentAddress` 与订单地址。旧池 `ADDRESSES`(32 条)/`random()`/`size()` **保留但不再调用**（回滚只改 Controller 调用）。
    - 校验：手机编号/订单号/产品必填；**订单号长度必须 > 10 位**；订单号全表唯一；**同一手机编号 7 天内已下过单 → 不禁止，只提示**（后端返 `{ok:false, needConfirm:true, msg, lastOrderNo, lastOrderTime}`，前端 `confirm` 确认后带 `force:true` 再提交一次即落库；重载 `FudaiService.save(..., boolean force)`）。页面上「没选产品或没填订单号」时保存按钮置灰不可点（`refreshSaveBtn()`）。
    - 列表列顺序：编号/手机编号/订单号/快递单号/产品/取件码/下单地址/下单时间/是否为返利；`下单地址` 列只显示「📍 复制」按钮不显示地址内容；快递单号/取件码待跟单补录。
    - **跟单 Tab**：搜索（手机编号/订单号/快递单号/取件码）+ 4 个筛选项（全部 / 待填快递单号 / **待填取件码** / 已完成），**进入默认停在「待填快递单号」**；卡片式（浅底 + 左侧强调条，同 `follower.html` 的 `.order`），每张卡直接填快递单号 + 取件码 → 「保存」→ `POST /{room}/api/zzz/fudai/save-follow`（body `{id, expressNo, pickupCode}`），后端写 `express_no` / `pickup_code` / **`follow_time`=now**；两个字段至少填一个；快递单号全表唯一（排除自身，重复报「快递单号已存在（#id）」）；两个都有 = 已完成（卡片变绿）。
27. **LCMS 列表列显隐（服务端配置表）**（`account.html` / `wc.html` / `order.html` / `miss.html`）：工具栏「⚙ 显示字段」→ 弹窗勾选列 + **可改「页面显示名称」** + **⠿ 拖动 / ↑↓ 调列顺序**（全选/全不选/恢复默认），至少保留 1 列，**操作列固定**；配置存 **`lcms_column_config`**（`page` / `table_name` / `column_name` / `show_flag` 1=显示 0=隐藏 / `label` 显示名称 / `sort_no` 列顺序 / `updated_at`，唯一 `(page,table_name,column_name)`）—— **不再用 localStorage**，换浏览器/重启不丢。
    - 后端 `ColumnConfigRepository`：`GET /api/lcms/column-config?page=account|order|wc|miss` 先 `seed()`——按 `PRAGMA table_info` 把表里**所有列** `INSERT OR IGNORE` 进配置（默认 `show_flag=1`、`label` 取 `export_column_label` 中文名、没有就用字段名、新列 `sort_no = MAX+1` 追加到最后），再用 `SELECT ... ORDER BY sort_no, id` 返回 `{column(下划线), key(驼峰), label, show, sort}`；`POST /api/lcms/column-config/save` body `{page, items:[{column, show, label, sort}]}` **只 UPDATE 已存在的行**（不凭空插数据；`sort` 可选，不传则保持原顺序）。早期行 `label` 是字段名占位，`export_column_label` 补了中文名后会**自动升级**（如 `lcms_order.scan_image` → 入库扫码图片），人工改过的不动。
- 前端 `cols.js`：列表顺序完全由 `merged()` 输出的 `cfg` 顺序（= `sort_no`）决定，页面 `buildTable()` 只需 `visCols()`（表头/筛选行/数据行同一循环，不会错位）；弹窗拖动**不移动被拖 DOM**（会中断 HTML5 拖拽），只在 `dragend` 时按「目标行 key + 前后」重排 `cur.cols` 再 `renderList()`；拖动/保存前必须 `syncFromDom()` 把勾选与列名写回 `cur.cols`（否则重绘会丢用户编辑）。
    - 前端统一用 `static/lcms/cols.js`：`LcmsCols.load(page)` 拉取并缓存 → `COLS_ALL = LcmsCols.merged(page, COLS)` 把「页面定义」与「配置」合并成 **数据库列顺序**，页面没定义的列自动 `{generic:true,text:true,clip:true}` **走通用文本渲染**（超 8 字截断、点击看全文），所以「全部显示」时就是表里的全部字段，不用改前端；`LcmsCols.openModal(page, COLS_ALL, cb)` 生成弹窗（`#lcmsColModal`，保存后重拉配置并回调）。
    - 页面侧套路：`visCols()` 返回 `COLS_ALL.filter(c=>c.show)`；`buildTable()`（表头 + 筛选行）与 `renderBody()`（数据行 + 空表 colspan）都用它；`readFilters()/matchAll()` 遍历 `COLS_ALL`（通用列取 `String(o[key])` 再比较，不能直接 `o[key].toLowerCase()`，数字会报错），导出另用 `readFiltersForExport()` 只遍历页面原有 `COLS`（避免把后端不认的字段塞给导出接口）。页面合成列（如订单页「关联账号」= `accountNames[o.accountId]`，取值 `account_no → douyin_no → user → #id`，与导出/筛选同口径）用 `{key:'account', column:'account_id'}` 指到真实列，保证列位置不乱。人员页字段少，不提供该按钮。
28. **ZDS 店铺来源分流刷新**（`shop.source` + `ShopRefreshService.refreshZds`）：`shop` 表新增 `source TEXT`（`ShangchengSchema.migrateShopTable` 幂等 `ALTER`）。
    - `source='ranking'` = 从「热门」排行榜加入；`source='catalog'` = 从「搜索所有」选品库加入（`ZdsController.addShop` 只认 `ranking`，其它/缺省一律 `catalog`）；页面 `shangcheng/zds/index.html` 的 `renderItems(items, source)` 把来源写进 `row.dataset.source`，`confirmAdd` 跟店铺数据一起上送。
- **「搜索所有」展示合并**（仅 ZDS，仅 show 层）：`mergeSameShopSameRate()` 按 `shopName|commissionRate` 去重，**保留第一条（上游顺序）** → 同一直播间多商品只显示一行；同店名不同返利仍多行；**「热门」不合并**；底部 `countText(items, source)`：`catalog` 显示「共 N 个直播间（已合并同店同返利的重复商品）」，`ranking` 仍是「N 个商品 · M 个直播间」。
    - 刷新：ZDS **每轮先拉一次排行榜**（`ZdsAuthService.rankingCandidates()` → `GET /user/order/orderRanking?type=2`，约 57 条）；**`ranking` 来源只用排行榜**定位（同店名 + `title` 归一化相等 → 相似度 ≥0.85 且差 ≥0.03 → 该店名在榜单仅 1 条时直取），榜单里没有 → `missCount+1`（不回退选品库）；**`catalog` 来源走原逻辑**（`productId` 反查 → 选品库标题 → 同直播间名取最新）；**`source` 为空（历史数据）先试排行榜，命中即回填 `ranking`**。排行榜拉取失败只记 WARN，热门来源本轮记 failed、**不计 miss**。
    - **重复行清理（2026-11-07，一次性）**：ZDS 同店名只保留 `id` 最大（最后加入）的一条，其余已删（44 行，161→117，0 重复）；清单存档 `data/_zds_dup_deleted_20261107.txt`。刷新**逐行**，不做同名挑选；客户页仍按 `market+shopName` 去重以防再重复：**佣金率高的优先 → 佣金相同取 `expireTime` 最晚的一条 → 再相同取 id 最大**（佣金缺失 / `expireTime` 为空或无法解析的排最后，解析失败不抛异常）。
    - 日志：`zds 刷新口令完成 共N个, 更新X个(排行榜命中R个, 按productId反查Y), 未匹配Z个, 失败W个`。

29. **人员简称 = 房间号（2026-12-04）**：`lcms_person.short_name` 就是房间地址，**新增人员时后端自动建房**（不再需要到「下单管理」手工建）。
    - 校验（`PersonController.save`，新增）：简称非空 → `RoomStore.validate()`（`[A-Za-z0-9]{1,32}`）→ **统一转小写**（Windows 目录不分大小写，防 `CXD`/`cxd` 撞同一目录）→ `PersonRepository.existsByShortName()` 查重 → `RoomStore.exists()` 查目录已存在。
    - **简称创建后不可修改**：编辑时前端 `readOnly`，后端对比原值不同即拒（房间地址已发客户，改名会断链）。
    - **建房顺序**：`RoomStore.create()` → `repo.insert()`；入库失败调 `RoomStore.deleteQuietly()` 删目录，不留空房间。
    - `RoomController` 手工建房间也**统一转小写**，与人员口径一致。
    - **房间功能开关在人员列表页底部的独立「房间配置」区块**（`person.html` 的 `#roomSwitches`，`.sw-room` 一行一个房间：`简称 + 14 个开关`），勾一下即时保存：`POST /api/lcms/person/room-settings` body `{id, field, value}`（`field` 必须是 14 个已知键，白名单校验 `isRoomSwitchField`）。**新增/编辑弹窗里不放开关**；人员卡片本身也不放（保持原样）。
    - `GET /api/lcms/person/list` 每条人员附带 `roomSettings`（读 `data/room/{简称}/settings.json`，房间不存在为 `null`，列表显示「未建房」）。

---

## 3. 改动路径（代码 → 文件 → 必更文档）

| 变更 | 必改文件 | 必更文档 |
|---|---|---|
| 账号字段 | `LcmsSchema` → `Account` → `AccountRepository`(MAPPER/insert/update) → `AccountImportService`(fieldOf/parseRow) → `AccountExportService` → `account.html` → 模板 xlsx | 手册 3.2 / 7.2；速查 4 |
| 人员简称（=房间） | `PersonController`(校验+建房+回滚) → `PersonRepository.existsByShortName` → `RoomStore.create/deleteQuietly` → `person.html`；房间开关：`/api/lcms/person/room-settings`（列表平铺勾选即存）；手工建房 `RoomController` | 速查 2.29 / 手册 3.4 / 7.4 |
| 订单字段 | `LcmsSchema` → `Order` → `OrderRepository` → `OrderController` → `OrderExportService` → `order.html` | 手册 3.3 / 7.3；速查 4 |
| 取号流程 | `TakeNumberController` → `TakeNumberService` → `AccountRepository` → `OrderRepository` → `ReportService` → `take-number.html` | 手册 8 / 14.1；`取号功能设计.md` |
| WC 取号 | `WcController` → `WcTakeNumberService` → `WcAccountRepository` → `PersonRepository` → `wc.html` | 手册 3.2.1 / 6.6 / 14.6 |
| WC 导入导出 | `WcImportService` / `WcExportService` → `lcms/wc.html` | 手册 7.7 / 13.1 |
| WC 管理页 | `WcController`(/api/lcms/wc/*) → `WcAccountRepository` → `lcms/wc.html` | 手册 7.7 / 13.1 |
| 改单报单 | `RebillController`(/api/lcms/rebill/*) → `RebillService` → `RebillRepository` + `RebillPendingStore` → `lcms/rebill.html`（「＋ 用原订单填入」读 `GET /api/lcms/rebill/backup-orders`，`listBackupOrders` 手拼驼峰 map 含 `payAmount`；重报时 `order_address`/`order_time` 取备份原值，未跟单行价格写 `pay_amount`） | 手册 7.9 |
| 后台补单 | `OrderAppendController`(/api/lcms/order/append/*) → `OrderAppendService` → `OrderRepository.insert` + `OrderRecordRepository.upsert` → `lcms/account.html`（只追加，不删单、不写 lcms_account） | 速查 2.24 / 5 |
| 新增账号模板 | `AccountTemplateController`(/api/lcms/account-template/{list,save,delete,used}) → `AccountTemplateRepository` → `lcms_account_template`；`account.html` 新增弹窗右上角「📋 模板」（7 字段 = 导入模板 7 列） | 手册 6.x 账号管理 |
| 取号地址 | `LcmsSchema` → `Account.takeAddress/addrCodes` → `TakeAddressService`（**按 `lcms_addr_slot` 配置生成 N 段 + 段编号**；`ensure()` 一次 UPDATE 写两列，空段跳过）→ `TakeNumberService` / `OrderAppendService` → `Order.orderAddress/addrCodes` → `take-number.html`（按 `addrSlots` 渲染） | 速查 2.25 / 4；手册 7.11 / 8；`取号功能设计.md` |
| 地址配置 | `AddrSlotController`(/api/lcms/addr-slot/*) → `AddrSlotRepository`（`lcms_addr_slot`）+ `TakeAddressService.previewBySlots()/previewOf()/regionTree()` → `lcms/roomctrl.html` 第 4 个 Tab（`#addrCfgView`，`addr.html` 仅跳转） | 手册 7.11；速查 2.25 |
| 跟单员页面 | `FollowerController` → `FollowerService` → `PersonRepository`/`OrderRepository` → `follower.html` | 手册 6.7 / 13.2 |
| 猛中福袋 | `LcmsSchema`(建表) → `com.lcms.fudai`(`FudaiController`/`FudaiService`/`FudaiRepository`/`FudaiOrder`) → `RoomStore.showFudai` → `lcms/roomctrl.html` + `nav.js` → `zzz/fudai.html` | 速查 2.26 / 4 / 5；手册 6.9 |
| 库管入库 | `WarehouseController` → `WarehouseService` → `OrderRepository`/`MissExpressRepository` → `warehouse.html`（Tab① 需入库 / Tab② 扫码：手输 + `Scan` 拍照/实时扫，命中即带留证图）；`MissExpressScheduler` | 手册 6.8 |
| 报单判定 | `ReportService` + `DxtClient` / `FsgClient` / `ZdsClient` | 手册 9.6；`报单记录表设计.md` |
| 店铺刷新 | `ShopRefreshService` + 各 `AuthService.refreshCandidates` + `ShopRepository` | 手册 9.8 / 14.4 |

> `shop` 表新增列：`offline`（1=已离线，客户页隐藏）、`missCount`（连续未匹配次数，dxt 达 3 次→offline）、`offlineAt`（首次离线时间）。`offline=1` 且过期 >10 天 → 每次刷新后自动删除。
| 房间开关 | `RoomStore` → `RoomController` → `lcms/roomctrl.html` → `nav.js` | 手册 5.3 / 6.1 |
| 快递规则 | `KuaidiColumnConfig`（**只存单号列**，`columns.json`）→ `KuaidiColumnDetector`（表头关键词首个命中 → 页面弹窗确认）→ `KuaidiScanService`（命中时在单号列右侧插入「取件状态」列并写已取件/部分取件；`setStatus` 手动改状态；`setCells` 编辑模式批量写）→ `KuaidiController` → `kuaidi/index.html`（点状态格可改；「编辑」= 类 Excel 单元格编辑 + Ctrl+C/V TSV；`?demo=1` 有演示数据） | 手册 10（10.4 / 10.6 / 10.8） |
| 通用扫码组件 | `static/scan/scan.js`（`Scan.pickImage({capture:true})` 直开相机 / `Scan.open` / `Scan.decodeFile` / `Scan.capabilities` / `Scan.sound('ok'|'dup'|'err')` 提示音+震动；依赖懒加载 `kuaidi/zbar-wasm.js`、`kuaidi/zxing.js`，`Scan.setLibBase()` 可改目录） | 手册 4.5 / 6.8 / 10.6 |
| SQL 权限 | `SqlController` + `ctrl_table` | 手册 3.7 / 7.7 |
| 数据库备份 | `DatabaseBackupScheduler`（`@Scheduled` cron `0 30 * * * *` → `VACUUM INTO` → `app.db.bak-yyyyMMddHHmm`，保留 7 天）+ `SqlController` 手动备份接口 | 速查 0；手册 15.2 / 13.1 |
| 列表列显隐 / 显示名称 | `LcmsSchema`(建 `lcms_column_config`) → `ColumnConfigRepository` → `ColumnConfigController` → `static/lcms/cols.js` → `account.html`/`order.html`/`wc.html` | 速查 2.27 / 4 / 5；手册 3.6.1 / 7.2 / 7.3 / 7.7 |
| 跟单时间配置 | `LcmsSchema`(建表+种子) → `FollowerDelayConfig`（`ApplicationReadyEvent` 加载一次） → `FollowerService.pendingAddressCond()/pendingTrackCond()/retryCheckTime()`；页面 `static/lcms/delay.html` + `FollowerDelayController` | 手册 6.x / 时间配置 |
| 新增平台 | 见手册 9.9 九步 | 手册 9；`商城平台对接指南.md` |

---

## 4. 表结构速查

- `lcms_account_template`: `id, name（唯一）, douyin_no, phone, email, verify_link, password, account_source, login_method, used_count, sort_no, created_at, updated_at`（新增账号模板，字段 = 「账号导入模板.xlsx」的 7 列；使用人/青少年/可用性/原因/截图**不进模板**）
- `lcms_account`: `id, douyin_no, phone, email, verify_link, password, login_method, user, teen_password, available, unavailable_reason, unavailable_image, account_source, account_no, ins_date, mod_date, take_address, addr_codes`（`take_address` = 取号地址 **N 段（`||||` 分隔）**，`addr_codes` = 与段同序的按钮编号；首次取号时一次写入并**永久固定**）
- `lcms_wc_account`: `id, wechat_no, wechat_password, a16_key, phone, verify_code, available, unavailable_reason, user, use_method, account_no, ins_date, mod_date, wechat_source`（唯一 `account_no`；`wechat_no` 导入去重；`wechat_source`=微信来源，后加列，老库启动时 ALTER 补）
- `lcms_order`: `id, account_id, order_no, status（=lcms_status.id 数字）, follow_system, product, express_no, express_time, express_address, no_express_reason, no_express_time, address_changed, address_change_result, no_change_address_reason, picked_up, express_status, arrived, pickup_code, arrived_remark, arrived_image, arrived_check_time, arrived_time, follower, order_time, payer, pay_amount, rebate_amount, rebate_rate, scan_express_no, is_refunded, address_change_time, refund_requested_at, refund_remark, order_address, addr_codes, scan_image, scan_express_no_time`（`arrived_time` = 跟单员点「已到货」的时刻，库管「到货超 36 小时未取件」计时起点；`refund_requested_at` = 跟单员**人工申请退款**的审计时间；`refund_remark` = 退款备注，确认已退款/无需退款/申请退款时**必填 ≤500 字**；**申请来源不存字段**，由 `resolveRefundFromTab()` 按「回退后会落到哪个 Tab」反推（无快递单号或未填是否改地址 → 需改地址；有单号且已填是否改地址 → 需要跟踪）；`order_address` = 下单地址，取号保存/后台补单时从 `lcms_account.take_address` **复制**；后几列为后加列，老库启动时按 `PRAGMA table_info` 检查后 ALTER 补）
- `lcms_person`: `id, name, short_name, position, relations, code`
- `lcms_order_delete` / `order_record_delete`: 改单备份表（原表全字段 + `id` 自增 + `deleted_at`，**无唯一索引**，允许同单多次删除）。⚠️ `RebillRepository.ORDER_COLS` / `RECORD_COLS` 是**写死的列清单**（备份/还原共用）；`lcms_order` 加列时**必须同步**加到这里 + 备份表，否则「撤销改单 / 60 分钟超时自动还原」会把新列丢成 NULL（`addr_codes` 已同步）
- `lcms_addr_slot`: `id, code（唯一：rand1..randN / fq / fd / nearby / community）, label, sort_no, enabled, kind, rule(JSON), remark, created_at, updated_at`；启动时**仅当表为空**写入默认 7 个按钮（随机地址 3 个 + 飞区 + 飞区详细 + 附近 + 小区），已有配置一律不动；配置只影响之后新生成的账号
- `lcms_order_express_log`: `id, order_id, event_type, value, follower, created_at`（快递事件流水，跟单/快递动作记一行，用于历史与统计）
- `lcms_follower_delay`: `id, config_key（启用位置）, config_name（启用说明）, hours（时间间隔·0~8760 整数小时）, created_at（插入时间）, updated_at（更新时间）`；键：`address_first`=4 / `track_first`=24 / `track_retry`=8 / `track_retry_nextday`=24 / `track_retry_48h`=48。启动 `INSERT OR IGNORE` 种子，`FollowerDelayConfig` 读一次；页面 `/lcms/delay.html` 可改，**改完重启生效**
- `lcms_miss_express`: `id, express_no（唯一）, product_name, image（留证图文件名，可空）, created_at, updated_at`（漏录快递：库管扫到未匹配单号先记产品；`MissExpressScheduler` 按 `lcms_follower_delay.miss_match`（默认1h，下限1h）调 `WarehouseService.matchMissExpress()`，匹配上就**真正入库**（与人工扫码一致：写订单 `scan_express_no`/`scan_image`/`picked_up` + 记流水），并回填 `updated_at`；另有 `MissExpressReconcileScheduler` **固定 12 小时**对账：真人已扫码入库的漏单也标记已匹配，订单 `scan_image` 为空时共用漏单图；管理页 `/lcms/miss.html`，删除记录按引用情况顺带删图）
- `lcms_status`: `id, name`
- `lcms_deleted`: `id, table_name, record_id, data, deleted_at`
- `lcms_column_config`: `id, page(account|order|wc|miss), table_name, column_name, show_flag(1 显示/0 隐藏), label(页面显示名称), sort_no(列顺序，可拖动调整), updated_at`（唯一 `(page,table_name,column_name)`）—— 列表列显隐/列顺序配置；**每次读取按 `PRAGMA table_info` 自动补齐新增列**（默认显示、排到最后），页面加字段不用手工插行
- `ctrl_table`: `id, table_name, is_delete, id_update`
- `export_column_label`: `id, table_name, column_name, label`（唯一 `(table_name,column_name)`）—— 导出用字段中文名（SQLite 无列注释），`LcmsSchema.seedExportLabels()` 启动幂等 seed，**已存在不覆盖**（可直接改表改中文名）
- `shop`: `id, market, logo, shopName, shareLink, productId, title, expireTime, commissionRate`
- `brand`: `id, market, logo`（唯一 `(market,logo)`）
- `order_record`: `market, orderId, accountId, shopName, productName, productImg, shareLink, payAmount, commissionRate, commission, quantity, statusCode, statusText, bindStatus, riskType, afterSalesStatus, settleStatus, settleTime, settleAmount, refundTime, refundAmount, isRefunded, refundDetected, refundDetectedAt, orderCreateTime, reportTime, selfRemark, createdAt, updatedAt`（唯一 `(market,orderId)`）
- `address`: `id, address, count`
- `lcms_fudai_order`: `id, phone_no, order_no（唯一）, express_no（唯一）, product, pickup_code, order_address, order_time, is_rebate, follow_time, scan_express_no, picked_up, pickup_time`（猛中福袋；独立表，`order_address` = 创建时快照，`is_rebate` 0=否 1=是；`follow_time` = 跟单页保存快递单号/取件码的时间；`scan_express_no` / `picked_up` / `pickup_time` = 入库模块预留，目前只建列不写）
- **DXT 返利快照**（独立模块 `com.rebate.dxt`，详 `DXT返利快照设计.md`）：
  - `dxt_item_snapshot`: `stat_date, captured_at, item_id, shop_name, item_name, brand_id, brand_name, category_id, category_name, commission_rate, subsidy_rate, share_link, cover_url, expire_time, favorite, rank_no`（唯一 `(stat_date,item_id)`）
  - `dxt_brand_snapshot`: `stat_date, brand_id, brand_name, category_id, category_name, item_count, rated_count, max_rate, min_rate, avg_rate, median_rate, max_subsidy, avg_subsidy, top_item_id, top_item_name, top_rate`（唯一 `(stat_date,brand_id)`）
  - `dxt_category_snapshot`: `stat_date, category_id, category_name, item_count, brand_count, max_rate, avg_rate, median_rate, top_item_id, top_item_name, top_rate`（唯一 `(stat_date,category_id)`）
  - `dxt_snapshot_log`: `stat_date, started_at, finished_at, page_count, item_count, brand_count, category_count, total_reported, user_commission_factor, user_subsidy_factor, elapsed_ms, status, message`（唯一 `stat_date`）

---

## 5. 接口速查

**LCMS**

```
GET  /api/lcms/summary
GET  /api/lcms/{account|order|person|status}/list
POST /api/lcms/{account|order|person|status}/save
POST /api/lcms/{account|order|person|status}/delete?id=
POST /api/lcms/{account|order}/import | export
GET  /api/lcms/order/options
GET  /api/lcms/order/append/hint?accountId=   (账号现有订单/状态统计/默认下单员/人员，只读)
POST /api/lcms/order/append/preview            (单号预查，不落库；body {accountId, orderNo})
POST /api/lcms/order/append/save               (只追加新增订单；body {accountId, follower, payer, orders:[{orderNo,status,product}]})
POST /api/lcms/sql/execute
POST /api/lcms/upload ; GET /api/lcms/file/{name}
GET  /api/lcms/thumb?src=&w=      (缩略图：src=原图站内地址，w 默认 80、上限 400；缓存 data/lcms/thumbs/)
GET  /api/lcms/column-config?page=account|order|wc   (列表字段配置：全部列 + show + label + sort，按 sort_no 排序，自动补齐)
POST /api/lcms/column-config/save                    (body {page, items:[{column, show, label, sort}]}，只更新已有行；sort 可选)
GET  /api/lcms/wc/list ; GET /api/lcms/wc/template
POST /api/lcms/wc/{save|delete?id=|import|export}
```

**房间 / 中转 / 地址 / 取号**

```
POST /api/rooms ; GET /api/rooms?key= ; POST /api/rooms/settings
GET|POST /{room}/api/zzz/text
GET|POST|DELETE /{room}/api/zzz/files[...]
GET  /{room}/api/zzz/{shops|address|file-enabled}
GET  /{room}/api/zzz/take-number-enabled   (= showTakeNumber && 该房间人员 position='下单员'；所有 take-number 业务接口在 guard 里同判定，未满足返 {ok:false,msg:"取号页面未开启"})
POST /{room}/api/zzz/address/use
POST /{room}/api/zzz/take-number/{take|unavailable|preview|save|upload}   (unavailable/save 的 body 必带 accountId)
GET  /{room}/api/zzz/take-number/account/search?keyword=   (空闲账号模糊搜索，关键字 ≥6 位，最多 20 条)
POST /{room}/api/zzz/take-number/account/use               (使用指定空闲账号；body {id})
POST /{room}/api/zzz/take-number/douyin-no                 (补录抖音号，立即写库；body {accountId, douyinNo}，>6 位)
GET  /{room}/api/zzz/take-number/{current|images/{name}}
GET  /{room}/api/zzz/verify-link?url=          (返 {status,isHtml,body}；弹窗渲染统一走 static/common/verify-render.js)
GET  /{room}/api/zzz/wc-enabled        (最外层恒 false)
GET  /{room}/api/zzz/wc/current
POST /{room}/api/zzz/wc/{take|save}
GET  /{room}/api/zzz/follower-enabled
GET  /{room}/api/zzz/fudai-enabled
GET  /{room}/api/zzz/fudai/{address|list}
POST /{room}/api/zzz/fudai/save                 (body {phoneNo, orderNo, product, isRebate})
POST /{room}/api/zzz/fudai/save-follow          (body {id, expressNo, pickupCode}；跟单保存时间后端自动写)
GET  /{room}/api/zzz/follower/{summary|orders?personId=&tab=}
POST /{room}/api/zzz/follower/{refund|express|no-express|address-changed}
POST /{room}/api/zzz/follower/refund-request      (Tab②/③ 人工申请退款 → status 置「被退款」，进 Tab①；body {orderId, from})
POST /{room}/api/zzz/follower/refund-cancel       (Tab① 撤销人工申请 → 按 follow_system 反推恢复 已跟单/直下商品；body {orderId})
POST /{room}/api/zzz/follower/refund-to-direct    (Tab① 无需退款 → status 改「直下商品」+ is_refunded=0，流转到 Tab②；body {orderId})
GET|POST|DELETE /api/addresses[...]?key=
```

> 取号保存 `save` body：`{payer, orders:[{orderNo, status, product, payAmount}], douyinNo}`；跟单失败行 `status ∈ {直下商品, 商城下单}` 且 `product` 必填，`payAmount`（价格）**选填** → 写 `lcms_order.pay_amount`（用于算利润；可带 ¥/￥/千分位逗号，非法或负数报错）。账号 `douyin_no` **为空**时 `douyinNo` 必填且**必须 >6 位**（后端在清空旧单前校验并补写，已有值不覆盖）；前端另有 `POST /douyin-no` 可填完立即保存（成功后**只重绘账号卡片 `#acctCard`**、不调 `load()`，避免冲掉已填订单/判定），保存后该字段按普通账号字段展示（抖音号/手机号/邮箱号/密码点一下即复制）；`unavailable` body 的 `douyinNo` 可选（有值才补写，同样要 >6 位）。
> WC 保存 `save` body：`{available:"1|0", unavailableReason, useMethod}`；`0` 时原因必填（如 密码不正确 / 验证码链接不正确）。

**快递**

```
GET  /{room}/api/kuaidi/data
POST /{room}/api/kuaidi/{scan|upload}
GET  /{room}/api/kuaidi/{download|image/{index}}
```

**商城**

```
POST /api/admin/{login|logout} ; GET /api/admin/status
GET|POST /api/{m}/{captcha|login|status|catalog/items}   (zds 无 captcha)
GET  /api/zds/ranking?type=2
GET|POST|DELETE /api/{m}/{brands|shops}[...]
GET  /{room}/api/zzz/shops
```

> 品牌下拉：`/brands` 后端按拼音 A-Z 排序；页面记住本次会话最后选择的品牌。

---

## 6. 状态速查

- **取号 phase**：`none`（无号）→ `pending`（有号待判定）→ `done`（已流转）。
  - `available`：空 → `0`（不可用完成）或 `1`（可用并保存）。
  - 前端两步 + 弹窗：`edit` 录入 →（点保存，只走 `/preview` 预查，**不写库**）→ `review` 核对（账号信息 + 订单，无是否可用/下单员/付款人）→ 点「下一步」弹窗「是否提交？」→ 选「是」才 `POST /save` → `saved` 已保存页（账号编号 + 「再取一个号」）；选「否」留在核对页不提交。
- **WC phase**：同取号 `none → pending → done`；**无报单/预览/截图**环节；`available=0` 原因必填，`available=1` 写 `account_no`；保存后「下一步」确认，再点「取号」。
- **账号编号 `account_no`**：`人员代号(lcms_person.code)` + (**该房间已用最大序号 + 1**)，用 `MAX` 不用 `COUNT`（计数会因不可用/删除回退 → 撞唯一索引 `idx_lcms_account_account_no`）。预览与落库同一公式（`TakeNumberService.nextAccountNo()`，取号页 pending 时展示的就是这个值）；写入一律 `AccountRepository.updateAccountNoIfBlank()`（**只在为空时写**，幂等，重存/编辑不改已有编号）；`release()` 释放账号时清空编号；`LcmsSchema.backfillAccountNo()` **启动时回填一次**（只补「user 非空、编号为空、且（available<>'0' 或 已有订单）」）。**历史坑**：以前只在 `save()` 的 `if (!reSave)` 分支写编号 → 导入/手工新增/订单页直接建的账号永远没编号，订单页「关联账号」列就退化成显示抖音号。
- **订单**：`已跟单` / `直下商品` / `商城下单` / `被退款`（状态字典可增删；`商城下单` 由取号跟单失败时选择）。
- **快递**：`未取件` → `部分取件`（一票多件扫到部分）→ `已取件`。

---

## 7. Top 技术债（改之前先看）

- **TD-01** `TakeNumberService.save` 非事务：先删旧单再逐单落库，中途失败会部分写入。
- **TD-03** `AccountImportService.fieldOf`：「不可用原因」会先命中「可用」→ 识别成 `available`。
- **TD-04** 列表/导出全量加载 + 前端筛选；数据量大时慢。
- **TD-05** `ReportService.report` 每单串行查 3 平台；平台支持 ≤50 批量。
- **TD-08** 多个单例 `synchronized`；跨房间互相阻塞，宜改按 room 锁。
- **TD-09** `verify-link` 转发任意 http(s)，有 SSRF 风险。

### 验证码弹窗渲染（`static/common/verify-render.js`，5 个页面共用）

- `isHtml=true` → **`iframe src = 原链接`**（绝不用 `srcdoc`：脚本不执行、相对请求打到本站）。
- `sandbox = allow-scripts allow-same-origin allow-forms allow-popups allow-popups-to-escape-sandbox allow-storage-access-by-user-activation`（`allow-same-origin` 必需，否则站点脚本/localStorage 失效）。
- **提示文字 + 「在新窗口打开」按钮固定在 iframe 上方（弹窗顶部）**，避免弹窗内滚动后看不到。
- **4 秒未触发 `load`** → 自动 `window.open` 新窗口打开；新窗口被拦截 → 提示变红字 + 按钮变红底「手动打开验证码页」；弹窗已关闭则不自动开。
- `isHtml=false` → 纯文本 `pre-wrap` 显示。
- ⚠ 5 个引用页的 `<script src="/common/verify-render.js?v=YYYYMMDD">` **带版本号**；改这个 JS 后要把版本号一起改掉，否则浏览器用缓存的旧版（表现为"改了没生效"）。
- **TD-10** `SqlController` 不拦 INSERT/CREATE，仅拦 UPDATE/DELETE/危险 DDL。
- **TD-14** `account_no` 并发保存可能撞唯一索引。

---

## 8. 正确性检查（AI 静态）与人工回归

> AI 不运行代码。改动 ≤200 行只用 `get_errors`；>200 行再做下面的静态自查；人工回归由用户按需执行。

**静态自查（AI）**
- 字段名：实体 ↔ 建表 SQL ↔ MAPPER ↔ 前端 `f_xxx`
- 接口：Controller 路径 ↔ 前端 fetch 路径
- 约束：`order_no` / `account_no` 唯一、`available` 语义、房间号校验
- 安全：文件路径 `getFileName()`、公开接口不泄露上游
- 响应：LCMS 仍为 `{ok,data,msg}`

**人工回归（用户执行）**

- **账号**：新增/编辑/删除；导入正常 + 导入含错（验证原子）+ 导出。
- **订单**：已跟单无系统、有快递无是否改地址、未改地址无原因、重复订单号。
- **取号**：取号 → 不可用；可用 → 预览 → 保存（核对页，不写库）→ 下一步弹窗选「是」（落库）→ 已保存页；上一步可回改且保留填写内容；无空闲；订单号 <10 位；跟单失败默认直下商品（可改商城下单），产品必填。
- **WC**：开关显隐；取号；不可用未填原因拦截；可用保存后 `account_no` 落库；导入重复微信号拦截且整批不落库；模板下载 / 导出列完整。
- **快递**：单件 / 多件部分 / 多件全部 / 未匹配 / 重复扫码。
- **商城**：登录、搜索、加/删店铺、客户页分组复制；日志 `刷新店铺口令完成`。
- **SQL**：密码错误、多条语句、UPDATE 无权限、授权后成功、DROP 拒绝。
- **房间**：创建、6 个开关、客户导航显隐。

---

## 9. 文档同步（强制）

> 代码改动只要涉及下列内容，**必须**同步更新对应文档，否则视为未完成。

| 代码变更 | 必须更新 |
|---|---|
| 表 / 字段 | 手册第 3 章 + 第 7 章对应页 + 若涉及取号则第 8 章；速查 4 |
| 接口路径/参数/返回 | 手册第 13 章 + 对应功能章节；速查 5 |
| 业务流程/状态流转 | 手册第 8/9/10 章 + 第 14 章；速查 6 |
| 房间开关/默认值 | 手册 5.3 / 6.1；速查 3 |
| 新增平台 | 手册 9 + 9.9 + `商城平台对接指南.md`；速查 3 |
| 已知问题/优化 | 手册 17.3；速查 7 |
| 任何以上改动 | 本文对应小节 |

- 代码与文档冲突：以代码为准，立即修正文档。
- 提交说明写「已更新文档：<章节>」。
- 新增文档：在手册「附：相关文档」加链接，并在新文档顶部加回链。

---

## 10. 章节索引（只读需要的）

- 1 总览 / 页面路由 → 2 配置目录 → 3 数据表
- 5 下单管理（lcms/roomctrl.html，导航显示名；文件名不变） → 6 房间页 → 7 LCMS → 8 取号
- 9 商城/三平台 → 10 快递 → 11 生图 → 12 极画
- 13 接口总表 → 14 状态流转 → 15 排错 → 16 代码地图 → 17 开发与优化
