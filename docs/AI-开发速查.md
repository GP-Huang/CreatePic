# AI 开发速查（喂给 AI 用）

> **用法**：每次开发前把本文件喂给 AI（约 3k token）；**不要**整份喂 `系统使用手册.md`（约 2 万+ token）。
> **细节**：按本文末尾「章节索引」只读手册对应小节。
> **冲突**：代码与文档不一致时，**以代码为准**，并立刻修正文档。
> **强制**：改代码涉及字段/表/接口/流程/状态/开关/默认值/校验 → 必须更新文档（见第 9 节）。

---

## 0. 基础

- Spring Boot 3.3.5 / Java 17 / 端口 `8080`
- SQLite：`./data/app.db`（`JdbcTemplate`）；建表在各 `*Schema` 的 `@PostConstruct`
- 前端：`src/main/resources/static/**`，纯 HTML/JS，无构建
- **AI 不主动编译/运行**：不执行 `mvn` / `java -jar` / 启动服务，除非用户明确要求
- **默认快模式**：改动 ≤200 行 → 改完只用 `get_errors` 确认无语法/类型/引用错误即结束
- **改动 >200 行** → 再做逻辑自查（流程/边界/字段与 SQL/接口与前端/约束语义）
- 静态资源改动由用户自行打包/重启
- **弹窗交互（LCMS）**：点遮罩/空白处**不关闭**；`common.js` 会自动在每个 `.modal-card` 右上角插 `<button class="m-x">×</button>`（`MutationObserver` 覆盖动态弹窗），新弹窗保持 `.modal > .modal-card` 结构即可自动带叉
- **列表页通用交互（LCMS，账号/订单/WC 已接入）**：`LcmsHBar.bind(document.querySelector('.table-wrap'))` → 屏幕底部固定横向滚动条（与表格双向同步，`.list-hbar`，仅横向溢出时显示 + `body.has-hbar` 留 22px，`MutationObserver` 自动重对齐）；`LcmsRowSelect.bind(document.querySelector('.acct-table'))` → 点行选中加深（`.selected`，`#e4e9ff` + 首列左 3px 色条，再点取消，单选）。均只影响视觉。
- 默认口令：管理后台 / SQL 均为 `hgp123456`（`ROOM_ADMIN_KEY` / `LCMS_SQL_PASSWORD` 可覆盖）
- **数据库备份**：`DatabaseBackupScheduler` 每小时 **:30** 把整库备份到 `data/backup/app.db.bak-yyyyMMddHHmm`，保留 7 天（保留 24×7 份）；手动 `POST /api/lcms/sql/backup` body `{password}`；恢复必须停服务后拿备份文件覆盖 `data/app.db` 并删除 `-wal/-shm`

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
3. `lcms_account.user` = 房间名，**取号时只写一次**。主动搜索使用账号（`/take-number/account/use`）同样是条件写入（仅 `user` 为空时），并清空 `available/原因/截图` 回到待判定；切换时本房间其他**待判定**账号 `user` 置空释放回池（同房间只允许一个当前号）。
4. `available`：`1`=可用、`0`=不可用、空=待判定。
5. 房间号 `[A-Za-z0-9]{1,32}`；房间不存在 → `404 {"error":"地址不存在: xxx"}`。
6. 订单号后端校验 `^\d{10,21}$`。
7. 「已跟单」判定：DXT/FSG `status ∈ {1,4}`；ZDS `bind_status == 2`。**FSG 例外**：退款不改 `status`（仍 1/4），退款后 `flowPoint` 变「退款」、`afterSalesStatus` 非「1」、`totalPayAmount` 归 0 —— `ReportService.fsgFollowing()` 已把前两个信号判为「已退款」（供退款反查置「被退款」）。
   - **平台未登录/查询异常时不再静默当「直下商品」**：`ReportService.report()` 内部走 `reportChecked()`，若查不到且有平台不可用（DXT/FSG/ZDS）→ **抛异常**，前端直接提示「商城平台未登录/不可用：DXT；无法确认订单是否已跟单，请先到商城页登录后重试」。**不做自动重登、不做自动巡检**（客户看到提示人工登录即可）；`reportChecked()` 返回 `{record, unavailable[]}` 供需要自行处理的调用方使用。
     - **但单号格式类业务错误不算「不可用」**（`isOrderFormatIssue()`）：异常消息含「订单号格式 / 订单号不正确 / 订单号非法 / 为空」→ 视为**该平台无此单**，不记 `unavailable`、不拦保存（否则会误报成未登录）。FSG 实际只接受 **19 位**纯数字（传 17 位报 `fsg返回错误[500]: 订单号格式错误`）。
8. SQL：一次一条；UPDATE/DELETE 受 `ctrl_table`；`drop/alter/attach/detach/vacuum/reindex` 禁止。
9. 文件：`Paths.get(name).getFileName()` + 目录归属校验。
10. 对外店铺只返回 `shopName/shareLink/logo/initial/market`，不泄露上游；`expireTime` 已过期的不返回（空/无法解析则保留）；响应另有 `enabled` / `brandSummary`（房间开关 `showBrandSummary`，默认 false）。
11. 管理鉴权：`room.admin-key`（房间/地址）、`/api/admin/login` Session（商城）、`lcms.sql-password`（SQL）。
12. 报单写库：已跟单 → `order_record` + `lcms_order`（状态「已跟单」，带 `pay_amount / rebate_amount / rebate_rate`）；跟单失败 → 只写 `lcms_order`，状态由前端下拉框给出（默认 `直下商品`，可改 `商城下单`），`product` 必填，**金额三字段保持空**；后端缺 status/product 即报错。金额补算：`OrderRecordRepository.upsert` 前若 `commission` 空/0 且 `payAmount>0 & commissionRate>0` → `实付×率/100` 四舍五入 2 位（不覆盖已有值）。历史数据由 `LcmsSchema.backfillAmounts()` **启动时跑一次** + `AmountBackfillScheduler` **每 5 分钟跑一次**（幂等、只补空值、不覆盖已有值；`lcms_order` 三字段按订单号从 `order_record` 回填，无关联的普通单保持空），无需手工 SQL。
13. `lcms_wc_account` 与 `lcms_account` **完全独立**；WC 不写任何订单/报单。
14. `lcms_wc_account.user` = 房间名（取号只写一次）；`available` 1/0/空 语义同上；`account_no` 唯一，仅 `available=1` 保存时写入 = 人员代号 + 该房间 `available='1'` 数量。LCMS 保存校验：**微信号可空**（填了才查重），微信号/微信密码/A16/手机号/验证码 5 个字段中至少 2 个「去空白后 ≥10 字符」的有效值；导入仍要求微信号必填且唯一。
15. 跟单员页：房间开关 `showFollower` **且** 人员 `position=跟单员`；数据范围 = relations 里的下单员 → `lcms_account.user`；只能改 `is_refunded`（仅允许 1）/ `express_no`+`express_time`+`express_address` / `no_express_reason`+`no_express_time` / `address_changed`+`address_change_result`+`no_change_address_reason` / `arrived`+`pickup_code`+`arrived_remark`+`arrived_image`+`arrived_check_time`（Tab③）+ 自动写 `follower`，**不能改 status**；`is_refunded` 三态（NULL 未填 / 0 不退款 / 1 已退款），状态按 `lcms_status.name` 匹配不写死 id。
    - Tab③ 待办 = 有单号 + 已填 `address_changed` + `scan_express_no` 空 + `arrived` 不是「是」+ 时间（两个常量：`TRACK_FIRST_DELAY="-24 hours"` 首次=填完单号/下单后 24h；`TRACK_NOT_ARRIVED_RETRY="-8 hours"` 选过未到货后按 `arrived_check_time` 计 8h）。
    - **Tab② 填快递单号前端提醒**：`m_expressNo` 长度 **≥ 18** 时点「保存」先 `alert('快递单号可能不正确…')` 并 `return`（不提交），同一个值再点一次才真正 `POST /express`（变量 `expressWarnedNo`，开/关弹窗时重置）。**纯前端**，后端 `saveExpress` 只校验非空、无长度上限。「修改快递单号」弹窗（`expressChange`）同样规则，变量 `expressChangeWarnedNo`。
    - `arrivedType`：`yes_code`（到货有码，取件码必填）/ `yes_nocode`（到货无码）/ `no_delivering`（未到货·派送中，`arrived_check_time`=now → **8 小时**后重现）/ `no_nextday`（未到货·隔日达，`arrived_check_time`=now+16h → **24 小时**后重现）/ `no_48h`（未到货，`arrived_check_time`=now+40h → **48 小时**后重现）/ `addr_fail`（改地址失败，逻辑与 `no_delivering` 完全一致，仅文案不同）/ `refund`（**需退款 → 转入 Tab①**）。旧值 `no` 等同 `no_delivering`。备注 `arrived_remark` 与图片 `arrived_image` 均选填（图片先 `POST /api/lcms/upload` 拿文件名）。确认到货会清空 `arrived_check_time`。
    - **Tab③ 取件码前端提醒**：选 `yes_code` 时若取件码**不包含「益乐」**，点「保存」先 `alert('地址可能错误…')` 并 `return`，同单同码再点一次才提交（变量 `arrivedCodeWarned`，成功后重置）。**纯前端**，后端只校验非空。三档未到货 `arrived` **都写「否」**，只靠 `arrived_check_time` 偏移区分（`PENDING_TRACK` 条件是 `arrived_check_time <= now-8h`，所以写未来时间＝延后提醒；`arrived_check_time` 因此**可能存未来时间**，但重新回到 Tab 时它已必然变为过去时间（≥ 8 小时前），卡片「上次确认」可直接展示；下拉回显统一「请选择」）。
    - **改快递单号（客服填错 / 商家换单，Tab②③ 卡片「修改」）**：`POST /{room}/api/zzz/follower/express-change` `{orderId, expressNo, reason?}` → `OrderRepository.changeExpressNo()` **只写 `express_no`（+ `follower`）**，不动 `express_time`（不重新计时）、不动 `arrived` / `pickup_code` / `arrived_check_time`、不动 `status` / `address_changed` → **单据留在原 Tab、状态不变**（2026-11 改：旧版重置时间会让单子从 Tab③ 消失 24h，清空到货字段会抹掉已确认状态）。校验：6~40 位、仅 `A-Za-z0-9-`、不能与原号相同、`scan_express_no` 非空（已入库）拒绝。历史写在 **`lcms_order_express_history(order_id, old_no, new_no, reason, follower, created_at)`**（`LcmsSchema` 幂等建表）+ `express_log` 记一条「修改快递单号」；卡片「历史 N」→ `GET /{room}/api/zzz/follower/express-history?orderId=`。Tab② 首次填单号也补记「填写快递单号」流水。**库管扫码按 `express_no` 匹配 → 换号后必须扫新号**。
    - **人工申请退款（Tab②「没有快递单号」选「需退款」/ Tab③「是否到货」选「需退款」）**：把 `lcms_order.status` 置为「被退款」并写 `refund_requested_at`=now（**审计时间**），订单随即进入 Tab①；不动 `is_refunded` / 快递 / 到货字段。与 `RefundCheckService` 自动反查**写成同一结果**，区分方式：
      - **人工申请** = `refund_requested_at` 有值
      - **系统反查发现** = 联表 `order_record.refundDetected = 1`（该表只覆盖「已跟单」，实测 65/65 全有快照；直下商品/商城单无快照，但系统反查本来就只查「已跟单」，故可区分）
    - **撤销**（Tab①「撤销申请」）：仅当 `refund_requested_at` 有值 **且** `refundDetected <> 1` **且** `is_refunded <> 1`；恢复状态按 `follow_system` 反推 —— 非空 →「已跟单」，空 →「直下商品」（Tab②/③ 只收这两种状态，而「已跟单」必然写 follow_system），并清空 `refund_requested_at`。系统反查判定的单不可撤销。
    - **退款备注必填**：`/refund`（已退款）、`/refund-to-direct`（无需退款）、`/refund-request`（申请退款）三种动作都必须带 `remark`（≤500 字），否则后端报「退款备注必填」；写入 `lcms_order.refund_remark` 并记流水。Tab① 卡片改为**页面内填写**（下拉 + 备注输入 + 保存按钮，不弹窗）；已确认退款（`is_refunded=1`）的单不再显示填写区；`/refund-cancel` 撤销时清空 `refund_remark`。
    - **Tab① 下拉按来源裁剪**：`refund_requested_at` 有值（来自 Tab②/③ 的人工申请）或 `refundDetected=1`（系统反查）时，**不提供「无需退款（转需改地址）」**，只留「已退款」；前者靠「撤销申请」退回原 Tab，后者系统已判定。卡片上显示「申请来源：来自『需改地址/需要跟踪』Tab」+ 申请时间（来源为推导，见上一条）。只有既非人工申请、也非系统发现的单（如「商城跟单失败」）才显示「无需退款」流转项。
    - **无需退款 → 流转 Tab②**（Tab① 弹窗下拉第三项「无需退款（转需改地址）」）：`status` 改「直下商品」、`is_refunded=0`（不退款）、`refund_requested_at` 清空（**流转后不可撤销**）、**`follow_system` 保持原值**（商城跟单失败类本来为空；原「已跟单」保留原平台），原状态/原跟单系统写入 `lcms_order_express_log`。流转后靠 Tab② 原有门槛（`status IN (已跟单,直下商品)` + 无单号且超 4h）立刻进入「需改地址」；填快递单号会写 `express_time`，**再 4 小时后**按原有规则进 Tab③「需要跟踪」。商城回查（只查`商城下单`）与退款反查（只查`已跟单`）都不会再改它。
    - **需改地址 Tab 的「小区地址」**：账号卡片「账号编号」**同一行右侧**放「小区地址」链接按钮，**每点一次取一条新的随机小区地址并复制**（前端 `copyRandomCommunity()` → `GET /{room}/api/zzz/follower/community-address` → `FollowerService.randomCommunityAddress()` → `TakeAddressService.randomCommunityOnly()`，复用 `copyText`）。**只返回小区那一段**（如 `益乐新村北三区5栋2楼302`），**不带姓名 / 电话 / 省市区详细地址**；取号页的那段仍用 `randomCommunityAddress()`（带 `COMMUNITY_PREFIX` 前缀，行为不变）。**纯随机调用：不落库、不读账号、不跟账号走**。
    - **需改地址 Tab 也能改快递单号**（2026-11）：快递单号旁显示「修改 / 历史 N」，`openExpressChange(orderId, 'address')` 复用同一个改单号弹窗与 `POST /follower/express-change`；不动 `address_changed` → 单子仍留在本 Tab；弹窗提示语按 `editing.fromTab` 区分。
16. **退款反查**（`RefundCheckService` + `RefundCheckScheduler`）：范围 = `lcms_order.status` 为「已跟单」+ **还没入库**（`scan_express_no` 为空；`express_no` 可有可无，关键是未扫码入库）+ 下单时间在窗口内（时间取 `order_record.orderCreateTime` → `lcms_order.order_time` → `order_record.reportTime`，都解析不出则不查）；**不看 `arrived` 是否到货**。**两档频率**：下单 0~24h 每小时、>24h 每 4h（**无 72h 上限**，`RefundCheckService.AGING_TO_HOURS = Integer.MAX_VALUE`），均启动 1 分钟后先跑一次；间隔可用 `lcms.refund-check.{initial-delay-ms,recent-delay-ms,aging-delay-ms}` 覆盖。按 `follow_system` 反查平台（`ReportService.stillFollowing`，只读查询，不会重新报单；**FSG 退款不改 `status`**，判据见第 7 条：`flowPoint` 含「退款/退货」或 `afterSalesStatus` 非空且 ≠「1」→ 判为已退款）；**不再跟单或查不到该单** → `lcms_order.status` = 「被退款」的 `lcms_status.id`（当前 3）+ `order_record.refundDetected=1`、`refundDetectedAt`=发现时间；**不改** `order_record.statusText`（平台字段）也不改 `isRefunded`（人工字段，跟单员 Tab① 仍作为待办）。接口异常/无 token **不判定**，下轮再查。
17. **商城下单回查**（`MallOrderFollowService` + `MallOrderFollowScheduler`）：`lcms_order.status` = 「商城下单」时，**下单 24 小时内每 30 分钟**（启动 1 分钟后一次）拿订单号去三平台 `reportService.report()` 重查；查到 → `order_record.upsert` + 状态改「已跟单」，并回填 `follow_system / product / pay_amount / rebate_amount / rebate_rate`；满 24 小时仍查不到 → 状态改「商城跟单失败」（以 `lcms_order.order_time` 计时）。
18. **DXT 返利快照**（`com.rebate.dxt` 独立模块，不涉 FSG/ZDS）：每天 04:00 + 手动 `POST /api/rebate/dxt/snapshot?password=`（密码同 `lcms.sql-password`）全量抓 `/catalog/items`（**单页上限 50**，约 112 次请求 / 30 秒）→ 写 `dxt_item_snapshot`（含 `rank_no`）+ `dxt_brand_snapshot`（均值/中位数只统 `rate>0`）+ `dxt_category_snapshot` + `dxt_snapshot_log`；同日重跑先删后插（幂等）；**只读上游**；暂不做历史清理。抓完重建 `dxt_shop_brand_map`：用 `shop.shopName` 三级匹配快照 `shop_name`（完全相同 → 去末尾“直播间” → 双向包含），命中多个品牌取商品数最多的；页面 `/lcms/rebate.html`。
19. **库管入库**（`WarehouseController` + `WarehouseService` + `MissExpressScheduler`）：房间开关 `showWarehouse`（默认关）**且** 房间 `position=库管` 才可访问；扫码 10~40 位快递单号匹配 `lcms_order.express_no`（未入库的）→ 命中写 `scan_express_no` + `picked_up`=是，记「取件入库」流水（`markScanned` 幂等：已入库的不重复写/不重复记流水）；已入库/已录漏单 → 提示；未匹配 → 记 `lcms_miss_express`（快递单号唯一）。**需入库卡片的快递单号行**在有改号记录时显示「历史 N」（`listInboundPending` 带 `express_history_count`）→ `GET /{room}/api/zzz/warehouse/express-history?orderId=` 只读弹窗（同 `lcms_order_express_history`）。**漏单自动入库**：`MissExpressScheduler` 每 1 小时调 `WarehouseService.matchMissExpress()`，把漏单表里 `updated_at` 为空的单号去 `lcms_order.express_no` 匹配，**一旦匹配上就按人工扫码入库同样处理**（写 `scan_express_no` + `picked_up`=是 + 记流水，操作人记「系统-漏单匹配」），再把该漏单 `updated_at` 设为入库时间。**需入库卡片右上角的账号编号可点**（`.badge-btn`）→ 弹窗显示该账号后台信息（账号编号/抖音号/手机号/邮箱/密码/验证码链接/登陆方式，空值不显示，点值即复制；关闭按钮在弹窗右上角，另支持点遮罩/Esc），数据走 `GET /{room}/api/zzz/warehouse/account-info?accountNo=` → `WarehouseService.accountInfo()` → `AccountRepository.findByAccountNo()`，返回 `{ok:true,data:{found,...}}`（未找到 `found=false`）；「获取验证码」复用 `GET /{room}/api/zzz/verify-link?url=`。整条链路**只读不写库**，鉴权同 `pending`（房间存在 + `service.enabled`）。
    - **入库写字段**：命中写 `lcms_order` 的 `scan_express_no` + `picked_up='是'` + `scan_image`（有图时）+ **`scan_express_no_time`=now**，并记一条「取件入库」流水；**重复入库**（同单号再扫）返回 `already=true`，**只刷新 `scan_express_no_time`**（`OrderRepository.touchScanExpressNoTime`，单号/图片不动，重复图后端删掉）；老库启动时 `LcmsSchema.backfillScanTime()` 从流水表 `MIN(created_at)` 回填。
    - **Tab② 扫码入口**：已接入通用组件（`/scan/scan.js`）——三个按钮（左→右）`🖼️ 选图`（`Scan.pickImage`，不带 capture）、`📷 拍照`（**`Scan.shoot`**：页面内取景 + 打开自动拍一张，与实时扫共用同一路流，关闭后保温 10 秒）、`🎥 实时扫`（`Scan.open({captureFrame:true})` 截当前帧，打开前先 `blur()` 收键盘，右上角有手电按钮，切后台自动关，**关闭后摄像头保温 10 秒、再开秒开**，`Scan.warm()` 可静默预热）；前端统一 `Scan.compress(file, 1920, 0.8)` 压成 JPEG 后 `POST /{room}/api/zzz/warehouse/scan-image`（multipart：`code` + `file`），后端存 `data/lcms/uploads/{uuid}.jpg` 并写 **`lcms_order.scan_image`**（该次命中的**所有**订单都写同一文件名）。**未匹配时图片不删**，文件名返回给前端，补产品提交 `/confirm` 时带 `image` 写入 **`lcms_miss_express.image`**，漏单自动匹配入库（`matchMissExpress`）时再回填到订单 `scan_image`；已入库/已录漏单则删图。无图时仍走原 JSON `/scan`（可带 `image` 文件名）。**声音反馈**：`Scan.sound('ok'|'dup'|'err')`（WebAudio 合成 + 震动，无音频文件/无网络 IO）——`ok` 660/880/1176 三短音 + 短震；`dup` 同一三短音 + **两下短震**；`err` 420→150Hz 颤音下滑 + 长震；请求异常/漏单保存不发声。**扫码后刷新** `loadPending()` 已防抖（600ms，连续扫只刷一次）。
    - **扫码页预载**：进入 Tab② 会先拉 `/pending` 建 `pendingSet`（单号大写归一化），扫到已知单号**本地立即 +1、并从缓存列表/Tab 计数里减 1**（乐观更新），随后请求后台校验；`unmatched/already/missed/异常` 会回滚计数并重新拉取。计数器「本次已入库 N 单」按单号 +1。
20. **BPS 商城（第 4 平台）**（`com/shangcheng/bps`）：**只做选品接入**，不参与报单/跟单/退款反查/口令刷新。API `https://api.bpshe.com/`，`POST account/account/login`（`loginType=password`，**无验证码**，账号来自 `bps.username/password` 配置）→ 头 `Authorization: <auth>`（**无 Bearer**）+ `UserId` + `AppId: vh` + `osType: h5`；选品 `GET mall/klLiveRoomProduct/queryKlLiveRoomProductQdH5Page?current=&pageSize=`（**`size` 无效、`pageSize` 上限 50**，`total` 是商品数非店铺数，按 `liveRoomName` 去重）；搜索只能 `brandName`/`liveRoomName` **精确**匹配，模糊匹配靠拉前 4 页本地过滤；映射 `shopName=liveRoomName`、`shareLink=miniapp`、`expireTime=validEndTime`、**`commissionRate=0`（上游为 null，页面固定显示 0%）**、`logo=`**用户手选**（**绝不自动用上游 brandName 建品牌**）。入口：`hgpadmin.html` 的 `MALLS` + `/shangcheng/bps`（`BpsWebConfig`）+ `zzz/merchant.html` 第 4 个 tab。详见 `BPS接口文档.md`。
21. **选品后台 `/xgcp.html`**（`com/xgcp/XgcpAuthController`）：独立口令 `xgcp.password`（默认 **654321**）→ Session 标记 `XGCP_OK`；页面**只有**「商城管理（仅 BPS，iframe 内嵌 `/shangcheng/bps`，无商城列表/返回）」和「地址库管理」（无房间管理、无口令输入）。`AdminAuthFilter` 对 `XGCP_OK` 只放行 `/api/bps/**` 与 `/shangcheng/bps`；`AddressController` 的增删查在 `XGCP_OK` 会话下免 `key`。
22. **商城分平台显隐**：房间设置除总开关 `showMerchant` 外，新增 4 个房间级开关 `showDxt / showFsg / showZds / showBps`（**默认全 false 不显示**，需在 hgpadmin 里逐个勾选，`RoomStore.showMall(room, market)` 仅 `true` 才可见）。`/api/zzz/shops` 会**过滤掉关闭商城的店铺**并返回 `malls` 开关表；`zzz/merchant.html` 据此隐藏 tab（并自动切到第一个可见商城）；`hgpadmin.html` 房间行末尾多了 4 个勾选框（标签就是 DXT/FSG/ZDS/BPS）。
23. **导出可选字段**（`ExportMetaService` + `ExportController`）：`GET /api/lcms/export/columns?table=` 用 `PRAGMA table_info` 返字段 + `export_column_label` 里的中文名（缺失回退字段名），表名走**白名单**（8 张表）；**三个导出接口都支持** `columns:[]`（不传=全部字段）：`POST /api/lcms/account/export`、`/api/lcms/order/export`、`/api/lcms/wc/export`，列顺序按**表结构顺序**，字段经 `sanitizeColumns` 过滤；表头一律用中文名。前端统一用 `common.js` 的 `pickExportColumns(table)`（返回 `Promise<string[]|null>`，默认全选 + `localStorage` 记住上次，单列只显示中文名），`account.html` / `order.html` / `wc.html` 均复用它，再把 `{...filters, columns}` POST 给后端。
24. **后台补单（账号页「＋ 新增订单」）**（`OrderAppendController` + `OrderAppendService`）：**只追加不覆盖** —— 绝不 `deleteByAccountId`、绝不 `update` 既有订单，**也不写 `lcms_account`**（不 `markAvailable` / `assignAccountNo` / `updateDouyinNo`）。报单判定与字段口径同取号页：`ReportService.report()` → 跟单成功写 `order_record.upsert` + `lcms_order.insert`（`已跟单` + `follow_system` + `product` + 金额三字段）；跟单失败必须 `status ∈ {直下商品, 商城下单}` 且 `product` 必填，金额三字段留空；`is_refunded` **一律不写**（NULL=未填，留给跟单员待办）。执行分两阶段：先对全部单号预查（不落库）→ 全部通过后在 `TransactionTemplate` 里统一 INSERT，任一失败整批不写。下单员默认值 = 该账号历史 `lcms_order.payer` 出现次数最多者（无则 `hgp`）；付款人 `self`→下单员、其他→`hgp`。前端点「＋」只预查当前那一行，已预查结果保留不重查。**注意：取号页 `TakeNumberService.save` 对已可用账号是「先删光旧单再重报」的覆盖语义（假提交），不要拿来复用。**
25. **取号地址 / 下单地址**（`TakeAddressService`）：绑定 **`lcms_account.take_address`**，格式 `随机地址||||附近地址||||小区地址`（三段都是**原样文本**，不再拆分或重组）。
    - **随机地址（2026-11 起）= 全国省市区随机**：`TakeAddressService.randomNationwide()` —— 省 / 市 / 区县 从内置 **`resources/data/china-regions.txt`**（`省|市|区,区,…`，**34 个省级行政区 / 148 市 / 990 区县**）随机取；**港澳台 + 西部偏远地区不生成**（`EXCLUDED_PROVINCES` = 香港 / 澳门 / 台湾 / 新疆 / 西藏 / 青海 / 内蒙古 / 宁夏 / 甘肃 / 海南，随机前从省份池过滤）；**城市级再排除 `EXCLUDED_CITIES`（当前仅杭州市）**；街道用通用路名池 `ROADS` + 门牌号、小区名池 `COMMUNITIES`（**100 个**）+ `1-20 幢`、后缀固定「放在代收点」；**姓名 = 百家姓前 100（`SURNAMES`）+ 常用名用字（`GIVEN_CHARS` 60 个）拼单/双字名（`randomName()`：60% 双字、40% 单字，名字首字不与姓重复）**（独立数组，不调用 `FudaiService`）；**电话 = `AddressText.randomPhone()`**。直辖市/特别行政区（省名==市名）只拼一次。输出仍是**单行** `收货人:X, 地址:省市区 路名N号 小区N幢放在代收点 电话:13x…`，`AddressText.render()` 拼电话。**数据文件缺失/解析失败 → 自动回退地址库 `randomFromLibrary()`**。
    - **附近地址 = 仍调地址库** `AddressRepository.findRandom()`，输出走 `com.database.address.AddressText.render()`：**地址原文 + 空格 + `电话:随机号`**（**单行，不用换行** —— 多行粘到单行输入框会丢掉电话，导出 Excel 也会变单元格内多行）。**不要再往外面包 `姓名:迪 电话:xxx 地址:`**（旧版这么干过，会拼出 `…地址:收货人:笛, 地址:…` 双层，已废弃）。附近地址最多重抽 5 次，按**去掉电话部分后的地址**比较尽量与随机那条不同（随机地址已全国化，两者基本不会相同）。
    - 旧数据：代码只处理新数据 —— `take_address` 为空才生成，非空原样复用；库里已有的历史数据由人工更新，**代码不做覆盖/修正逻辑**。
    - 小区地址 = 固定前缀 `TakeAddressService.COMMUNITY_PREFIX`（`姓名:迪 电话:19883177569 地址:浙江省杭州市西湖区丰潭路益乐新村北`）+ **四段随机组合**：区 `一~六`（`COMMUNITY_AREAS`，6）× 栋 `1-30` × 楼 `1-4` × 房号 `0-999`，例：`…益乐新村北三区12栋2楼586`（共 719,280 种）；**每个账号生成一次后固定**，不随刷新/重存变化。
    - 生成时机：`TakeNumberService.current / take / useAccount / save` 与 `OrderAppendService.append` 都调 `ensure()`，**为空才生成并写库**，非空原样复用 → 刷新、切回同一账号、修改重存**都不会变**；**换到别的账号则用那个账号自己的地址**（新账号没有就新生成）。
    - 订单落库：`lcms_order.order_address` = 保存时账号 `take_address` 的副本（`OrderRepository.insert` 写入；`update()` **不写** → 后台编辑订单不会改它；改单备份/还原已纳入 `RebillRepository.ORDER_COLS`）。
    - 页面：`take-number.html` 的 `accountCard()` 在「账号编号」下方固定**一行三格均分**（`.addr-row` grid）：随机地址 / 附近地址 / 小区地址；**只显示标签、不显示地址内容**，**点一下即复制该段完整地址**（复用 `copyText`，同「复制链接」）。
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
27. **LCMS 列表列显隐（服务端配置表）**（`account.html` / `wc.html` / `order.html`）：工具栏「⚙ 显示字段」→ 弹窗勾选列 + **可改「页面显示名称」** + **⠿ 拖动 / ↑↓ 调列顺序**（全选/全不选/恢复默认），至少保留 1 列，**操作列固定**；配置存 **`lcms_column_config`**（`page` / `table_name` / `column_name` / `show_flag` 1=显示 0=隐藏 / `label` 显示名称 / `sort_no` 列顺序 / `updated_at`，唯一 `(page,table_name,column_name)`）—— **不再用 localStorage**，换浏览器/重启不丢。
    - 后端 `ColumnConfigRepository`：`GET /api/lcms/column-config?page=account|order|wc` 先 `seed()`——按 `PRAGMA table_info` 把表里**所有列** `INSERT OR IGNORE` 进配置（默认 `show_flag=1`、`label` 取 `export_column_label` 中文名、没有就用字段名、新列 `sort_no = MAX+1` 追加到最后），再用 `SELECT ... ORDER BY sort_no, id` 返回 `{column(下划线), key(驼峰), label, show, sort}`；`POST /api/lcms/column-config/save` body `{page, items:[{column, show, label, sort}]}` **只 UPDATE 已存在的行**（不凭空插数据；`sort` 可选，不传则保持原顺序）。早期行 `label` 是字段名占位，`export_column_label` 补了中文名后会**自动升级**（如 `lcms_order.scan_image` → 入库扫码图片），人工改过的不动。
- 前端 `cols.js`：列表顺序完全由 `merged()` 输出的 `cfg` 顺序（= `sort_no`）决定，页面 `buildTable()` 只需 `visCols()`（表头/筛选行/数据行同一循环，不会错位）；弹窗拖动**不移动被拖 DOM**（会中断 HTML5 拖拽），只在 `dragend` 时按「目标行 key + 前后」重排 `cur.cols` 再 `renderList()`；拖动/保存前必须 `syncFromDom()` 把勾选与列名写回 `cur.cols`（否则重绘会丢用户编辑）。
    - 前端统一用 `static/lcms/cols.js`：`LcmsCols.load(page)` 拉取并缓存 → `COLS_ALL = LcmsCols.merged(page, COLS)` 把「页面定义」与「配置」合并成 **数据库列顺序**，页面没定义的列自动 `{generic:true,text:true,clip:true}` **走通用文本渲染**（超 8 字截断、点击看全文），所以「全部显示」时就是表里的全部字段，不用改前端；`LcmsCols.openModal(page, COLS_ALL, cb)` 生成弹窗（`#lcmsColModal`，保存后重拉配置并回调）。
    - 页面侧套路：`visCols()` 返回 `COLS_ALL.filter(c=>c.show)`；`buildTable()`（表头 + 筛选行）与 `renderBody()`（数据行 + 空表 colspan）都用它；`readFilters()/matchAll()` 遍历 `COLS_ALL`（通用列取 `String(o[key])` 再比较，不能直接 `o[key].toLowerCase()`，数字会报错），导出另用 `readFiltersForExport()` 只遍历页面原有 `COLS`（避免把后端不认的字段塞给导出接口）。页面合成列（如订单页「关联账号」= `accountNames[o.accountId]`，取值 `account_no → douyin_no → user → #id`，与导出/筛选同口径）用 `{key:'account', column:'account_id'}` 指到真实列，保证列位置不乱。人员页字段少，不提供该按钮。
28. **ZDS 店铺来源分流刷新**（`shop.source` + `ShopRefreshService.refreshZds`）：`shop` 表新增 `source TEXT`（`ShangchengSchema.migrateShopTable` 幂等 `ALTER`）。
    - `source='ranking'` = 从「热门」排行榜加入；`source='catalog'` = 从「搜索所有」选品库加入（`ZdsController.addShop` 只认 `ranking`，其它/缺省一律 `catalog`）；页面 `shangcheng/zds/index.html` 的 `renderItems(items, source)` 把来源写进 `row.dataset.source`，`confirmAdd` 跟店铺数据一起上送。
- **「搜索所有」展示合并**（仅 ZDS，仅 show 层）：`mergeSameShopSameRate()` 按 `shopName|commissionRate` 去重，**保留第一条（上游顺序）** → 同一直播间多商品只显示一行；同店名不同返利仍多行；**「热门」不合并**；底部 `countText(items, source)`：`catalog` 显示「共 N 个直播间（已合并同店同返利的重复商品）」，`ranking` 仍是「N 个商品 · M 个直播间」。
    - 刷新：ZDS **每轮先拉一次排行榜**（`ZdsAuthService.rankingCandidates()` → `GET /user/order/orderRanking?type=2`，约 57 条）；**`ranking` 来源只用排行榜**定位（同店名 + `title` 归一化相等 → 相似度 ≥0.85 且差 ≥0.03 → 该店名在榜单仅 1 条时直取），榜单里没有 → `missCount+1`（不回退选品库）；**`catalog` 来源走原逻辑**（`productId` 反查 → 选品库标题 → 同直播间名取最新）；**`source` 为空（历史数据）先试排行榜，命中即回填 `ranking`**。排行榜拉取失败只记 WARN，热门来源本轮记 failed、**不计 miss**。
    - **重复行清理（2026-11-07，一次性）**：ZDS 同店名只保留 `id` 最大（最后加入）的一条，其余已删（44 行，161→117，0 重复）；清单存档 `data/_zds_dup_deleted_20261107.txt`。刷新**逐行**，不做同名挑选；客户页仍按 `market+shopName` 去重（保留 id 最大）以防再重复。
    - 日志：`zds 刷新口令完成 共N个, 更新X个(排行榜命中R个, 按productId反查Y), 未匹配Z个, 失败W个`。

---

## 3. 改动路径（代码 → 文件 → 必更文档）

| 变更 | 必改文件 | 必更文档 |
|---|---|---|
| 账号字段 | `LcmsSchema` → `Account` → `AccountRepository`(MAPPER/insert/update) → `AccountImportService`(fieldOf/parseRow) → `AccountExportService` → `account.html` → 模板 xlsx | 手册 3.2 / 7.2；速查 4 |
| 订单字段 | `LcmsSchema` → `Order` → `OrderRepository` → `OrderController` → `OrderExportService` → `order.html` | 手册 3.3 / 7.3；速查 4 |
| 取号流程 | `TakeNumberController` → `TakeNumberService` → `AccountRepository` → `OrderRepository` → `ReportService` → `take-number.html` | 手册 8 / 14.1；`取号功能设计.md` |
| WC 取号 | `WcController` → `WcTakeNumberService` → `WcAccountRepository` → `PersonRepository` → `wc.html` | 手册 3.2.1 / 6.6 / 14.6 |
| WC 导入导出 | `WcImportService` / `WcExportService` → `lcms/wc.html` | 手册 7.7 / 13.1 |
| WC 管理页 | `WcController`(/api/lcms/wc/*) → `WcAccountRepository` → `lcms/wc.html` | 手册 7.7 / 13.1 |
| 改单报单 | `RebillController`(/api/lcms/rebill/*) → `RebillService` → `RebillRepository` + `RebillPendingStore` → `lcms/rebill.html` | 手册 7.8 |
| 后台补单 | `OrderAppendController`(/api/lcms/order/append/*) → `OrderAppendService` → `OrderRepository.insert` + `OrderRecordRepository.upsert` → `lcms/account.html`（只追加，不删单、不写 lcms_account） | 速查 2.24 / 5 |
| 取号地址 | `LcmsSchema` → `Account.takeAddress` → `TakeAddressService`（**随机地址 = `randomNationwide()` 全国行政区划**；附近地址 = `AddressRepository.findRandom`；电话 `AddressText.render`）→ `TakeNumberService` / `OrderAppendService` → `Order.orderAddress` → `take-number.html` | 速查 2.25 / 4；手册 8；`取号功能设计.md` |
| 跟单员页面 | `FollowerController` → `FollowerService` → `PersonRepository`/`OrderRepository` → `follower.html` | 手册 6.7 / 13.2 |
| 猛中福袋 | `LcmsSchema`(建表) → `com.lcms.fudai`(`FudaiController`/`FudaiService`/`FudaiRepository`/`FudaiOrder`) → `RoomStore.showFudai` → `hgpadmin.html` + `nav.js` → `zzz/fudai.html` | 速查 2.26 / 4 / 5；手册 6.9 |
| 库管入库 | `WarehouseController` → `WarehouseService` → `OrderRepository`/`MissExpressRepository` → `warehouse.html`（Tab① 需入库 / Tab② 扫码：手输 + `Scan` 拍照/实时扫，命中即带留证图）；`MissExpressScheduler` | 手册 6.8 |
| 报单判定 | `ReportService` + `DxtClient` / `FsgClient` / `ZdsClient` | 手册 9.6；`报单记录表设计.md` |
| 店铺刷新 | `ShopRefreshService` + 各 `AuthService.refreshCandidates` + `ShopRepository` | 手册 9.8 / 14.4 |

> `shop` 表新增列：`offline`（1=已离线，客户页隐藏）、`missCount`（连续未匹配次数，dxt 达 3 次→offline）、`offlineAt`（首次离线时间）。`offline=1` 且过期 >10 天 → 每次刷新后自动删除。
| 房间开关 | `RoomStore` → `RoomController` → `hgpadmin.html` → `nav.js` | 手册 5.3 / 6.1 |
| 快递规则 | `KuaidiScanService` → `KuaidiController` → `kuaidi/index.html` | 手册 10 / 14.3 |
| 通用扫码组件 | `static/scan/scan.js`（`Scan.pickImage({capture:true})` 直开相机 / `Scan.open` / `Scan.decodeFile` / `Scan.capabilities` / `Scan.sound('ok'|'dup'|'err')` 提示音+震动；依赖懒加载 `kuaidi/zbar-wasm.js`、`kuaidi/zxing.js`，`Scan.setLibBase()` 可改目录） | 手册 4.5 / 6.8 / 10.6 |
| SQL 权限 | `SqlController` + `ctrl_table` | 手册 3.7 / 7.6 |
| 数据库备份 | `DatabaseBackupScheduler`（`@Scheduled` cron `0 30 * * * *` → `VACUUM INTO` → `app.db.bak-yyyyMMddHHmm`，保留 7 天）+ `SqlController` 手动备份接口 | 速查 0；手册 15.2 / 13.1 |
| 列表列显隐 / 显示名称 | `LcmsSchema`(建 `lcms_column_config`) → `ColumnConfigRepository` → `ColumnConfigController` → `static/lcms/cols.js` → `account.html`/`order.html`/`wc.html` | 速查 2.27 / 4 / 5；手册 3.6.1 / 7.2 / 7.3 / 7.7 |
| 新增平台 | 见手册 9.9 九步 | 手册 9；`商城平台对接指南.md` |

---

## 4. 表结构速查

- `lcms_account`: `id, douyin_no, phone, email, verify_link, password, login_method, user, teen_password, available, unavailable_reason, unavailable_image, account_source, account_no, ins_date, mod_date, take_address`（`take_address` = 取号地址 `随机地址||||附近地址||||小区地址`，首次取号/使用账号时生成并**永久固定**，后加列启动时 ALTER 补）
- `lcms_wc_account`: `id, wechat_no, wechat_password, a16_key, phone, verify_code, available, unavailable_reason, user, use_method, account_no, ins_date, mod_date, wechat_source`（唯一 `account_no`；`wechat_no` 导入去重；`wechat_source`=微信来源，后加列，老库启动时 ALTER 补）
- `lcms_order`: `id, account_id, order_no, status（=lcms_status.id 数字）, follow_system, product, express_no, express_time, express_address, no_express_reason, no_express_time, address_changed, address_change_result, no_change_address_reason, picked_up, express_status, arrived, pickup_code, arrived_remark, arrived_image, arrived_check_time, follower, order_time, payer, pay_amount, rebate_amount, rebate_rate, scan_express_no, is_refunded, address_change_time, refund_requested_at, refund_remark, order_address, scan_image, scan_express_no_time`（`refund_requested_at` = 跟单员**人工申请退款**的审计时间；`refund_remark` = 退款备注，确认已退款/无需退款/申请退款时**必填 ≤500 字**；**申请来源不存字段**，由 `resolveRefundFromTab()` 按「回退后会落到哪个 Tab」反推（无快递单号或未填是否改地址 → 需改地址；有单号且已填是否改地址 → 需要跟踪）；`order_address` = 下单地址，取号保存/后台补单时从 `lcms_account.take_address` **复制**；后几列为后加列，老库启动时按 `PRAGMA table_info` 检查后 ALTER 补）
- `lcms_person`: `id, name, short_name, position, relations, code`
- `lcms_order_delete` / `order_record_delete`: 改单备份表（原表全字段 + `id` 自增 + `deleted_at`，**无唯一索引**，允许同单多次删除）。⚠️ `RebillRepository.ORDER_COLS` / `RECORD_COLS` 是**写死的列清单**（备份/还原共用）；`lcms_order` 加列时**必须同步**加到这里 + 备份表，否则「撤销改单 / 60 分钟超时自动还原」会把新列丢成 NULL
- `lcms_order_express_log`: `id, order_id, event_type, value, follower, created_at`（快递事件流水，跟单/快递动作记一行，用于历史与统计）
- `lcms_miss_express`: `id, express_no（唯一）, product_name, image（留证图文件名，可空）, created_at, updated_at`（漏录快递：库管扫到未匹配单号先记产品；`MissExpressScheduler` 每小时调 `WarehouseService.matchMissExpress()`，匹配上就**真正入库**（与人工扫码一致：写订单 `scan_express_no`/`scan_image`/`picked_up` + 记流水），并回填 `updated_at`）
- `lcms_status`: `id, name`
- `lcms_deleted`: `id, table_name, record_id, data, deleted_at`
- `lcms_column_config`: `id, page(account|order|wc), table_name, column_name, show_flag(1 显示/0 隐藏), label(页面显示名称), sort_no(列顺序，可拖动调整), updated_at`（唯一 `(page,table_name,column_name)`）—— 列表列显隐/列顺序配置；**每次读取按 `PRAGMA table_info` 自动补齐新增列**（默认显示、排到最后），页面加字段不用手工插行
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
POST /{room}/api/zzz/take-number/{take|unavailable|preview|save|upload}
GET  /{room}/api/zzz/take-number/account/search?keyword=   (空闲账号模糊搜索，关键字 ≥6 位，最多 20 条)
POST /{room}/api/zzz/take-number/account/use               (使用指定空闲账号；body {id})
POST /{room}/api/zzz/take-number/douyin-no                 (补录抖音号，立即写库；body {douyinNo}，>6 位)
GET  /{room}/api/zzz/take-number/{current|images/{name}}
GET  /{room}/api/zzz/verify-link?url=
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
- 5 hgpadmin → 6 房间页 → 7 LCMS → 8 取号
- 9 商城/三平台 → 10 快递 → 11 生图 → 12 极画
- 13 接口总表 → 14 状态流转 → 15 排错 → 16 代码地图 → 17 开发与优化
