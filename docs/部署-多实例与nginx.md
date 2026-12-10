# 多实例部署与 nginx 反代

> 回链：[`系统使用手册.md`](./系统使用手册.md)（总入口）｜ 相关：[`AI-开发速查.md`](./AI-开发速查.md)

**适用场景**：一台服务器上跑**多套 CreatePic**（例如「自用线上」+「给客户用一份」），各自独立数据库、独立端口、独立域名入口。

**核心原理**：本项目所有路径（`./data/app.db`、`app.log`、`./data/room`、`./data/shangcheng/*/session.json`…）都是**相对进程工作目录**的。所以**在不同目录启动 = 两套完全独立的数据**；端口与入口由启动参数 + nginx 决定，**不改一行 Java 代码、不用重新打包**。

---

## 目录

1. [目录结构](#1-目录结构)
2. [端口从哪来](#2-端口从哪来)
3. [start.sh（要改哪几行）](#3-startsh要改哪几行)
4. [环境变量（口令与平台账号）](#4-环境变量口令与平台账号)
5. [nginx：要追加什么](#5-nginx要追加什么)
6. [生效与验证](#6-生效与验证)
7. [要不要带历史数据](#7-要不要带历史数据)
8. [回滚](#8-回滚)
9. [常见问题](#9-常见问题)
10. [升级流程](#10-升级流程)

---

## 1. 目录结构

```
/home/hgp/
├── createpic/                  # 实例①（线上，8080）
│   ├── createpic-0.1.0.jar
│   ├── data/                   # app.db / backup / room / shangcheng ...
│   ├── app.log                 # log4j2 写，落在工作目录
│   └── start.sh
└── xg/                         # 实例②（8101）
    ├── createpic-0.1.0.jar     # 同一个 jar 复制过来，文件名可以一样
    ├── data/                   # 空目录，首次启动自动建表
    ├── app.log
    └── start.sh
```

规则：

- **jar 文件名可以相同**（不同目录 = 不同完整路径，互不干扰）；
- **绝对不能在同一个目录启动两次**（会抢同一个 `app.db` 和 `app.log`）；
- 只复制 **jar + start.sh**，**不要复制 `data/`**（需要历史数据见 [§7](#7-要不要带历史数据)）；
- `data/` 不需要手动建：`DatabaseConfig` 会建 `./data`，`RoomStore` 会建 `./data/room`。

---

## 2. 端口从哪来

`application.yml` 里写死 `server.port: 8080` 并被打进 jar，外部用命令行参数覆盖即可，**不用重新打包**。

**优先级（高 → 低）**：

```
命令行 --server.port  >  环境变量 SERVER_PORT  >  ./config/application.yml  >  ./application.yml  >  jar 内 application.yml
```

| 写法 | 结果 |
| --- | --- |
| `java -jar x.jar --server.port=8101` | ✅ `--` 参数必须写在 jar **之后** |
| `java -Dserver.port=8101 -jar x.jar` | ✅ `-D` 参数必须写在 `-jar` **之前** |
| `java --server.port=8101 -jar x.jar` | ❌ JVM 报 `Unrecognized option`，起不来 |

> 同一个实例**只保留一个端口来源**：脚本里传了 `--server.port`，就不要再在 `config/application.yml` 里写 `server.port`，否则排查时会出现"改了没生效"。

---

## 3. start.sh（要改哪几行）

整份脚本只有**顶部一行**需要按实例修改（`APP` / `PORT` / `COOKIE`）：

```bash
#!/bin/bash
# 实例目录 + 端口 + 会话 Cookie 名：复制到别的目录时【只改下面这一行】
#   线上实例：APP=createpic PORT=8080 COOKIE=JSESSIONID
#   新实例  ：APP=xg       PORT=8101 COOKIE=JSESSIONID_XG
APP=createpic PORT=8080 COOKIE=JSESSIONID

DIR="/home/hgp/$APP"
JAR="$DIR/createpic-0.1.0.jar"

# 切到实例目录：data/ 和 app.log 都跟着工作目录走，不 cd 会写到别的目录去
cd "$DIR" || { echo "目录不存在：$DIR"; exit 1; }

# ==================== 环境变量（本文件含明文口令：只留在这台机器上，不要外发/提交公开仓库）====================
export ROOM_ADMIN_KEY='hgp123456'          # 房间管理 /lcms/roomctrl.html
export SHOW_SQL='Y'                        # LCMS 导航是否显示 SQL 入口（Y 显示；不配/其它值隐藏）
export LCMS_SQL_PASSWORD='hgp123456'       # SQL 页 /lcms/sql.html
export XGCP_PASSWORD='654321'              # 选品后台 /xgcp.html
export DXT_USERNAME='' DXT_PASSWORD=''     # 四家商城账号（jar 内已无默认值，缺了会报「平台未登录」）
export FSG_USERNAME='' FSG_PASSWORD=''
export ZDS_USERNAME='' ZDS_PASSWORD=''
export BPS_USERNAME='' BPS_PASSWORD=''
# ==========================================================================================================

# 只按「完整 jar 路径」匹配进程，同机多实例（8080/8101）互不影响
if pgrep -f "$JAR" > /dev/null 2>&1; then
    echo "$APP 正在运行，先关闭..."
    pkill -f "$JAR"
    for i in $(seq 1 15); do pgrep -f "$JAR" > /dev/null || break; sleep 1; done
fi

nohup java -jar "$JAR" --server.port=$PORT \
  --server.servlet.session.cookie.name=$COOKIE \
  --server.tomcat.connection-timeout=1800s > /dev/null 2>&1 &
echo "$APP 已启动（端口 $PORT，Cookie $COOKIE）"

sleep 3
ps -ef | grep "$JAR" | grep -v grep
COUNT=$(ps -ef | grep "$JAR" | grep -v grep | wc -l)
if [ "$COUNT" -ge 1 ]; then
    echo "启动成功（java 进程数 $COUNT，端口 $PORT）"
else
    echo "启动失败，请查看 $DIR/app.log"
fi
```

### 三个关键点

| 点 | 说明 |
| --- | --- |
| `pkill -f "$JAR"`（**完整路径**） | 老版本用短文件名 `pkill -f "createpic-0.1.0.jar"`，同机多实例会把**另一个实例一起杀掉**（实测会把 8101 干掉）。必须按完整路径匹配 |
| `cd "$DIR"` | 不 cd 的话 `data/`、`app.log` 会写到执行脚本时所在的目录，两个实例就串库了 |
| `--server.servlet.session.cookie.name` | 浏览器 **Cookie 不区分端口**。如果两个实例用「同域名不同端口」暴露，共用一个 `JSESSIONID` 会互相覆盖、来回掉登录，必须各用各的名字（不同域名则可有可无） |

---

## 4. 环境变量（口令与平台账号）

`application.yml` 中所有敏感项都是 `${ENV:默认}` 形式，**在 start.sh 里 `export` 即可覆盖**（必须 `export`，否则子进程 `java` 读不到）。

| 环境变量 | 覆盖的配置 | 说明 |
| --- | --- | --- |
| `ROOM_ADMIN_KEY` | `room.admin-key` | 房间管理 `/lcms/roomctrl.html` 口令（房间/地址库/商城登录）**必填** |
| `LCMS_SQL_PASSWORD` | `lcms.sql-password` | SQL 页 `/lcms/sql.html`、手动备份、DXT 快照接口 **必填** |
| `SHOW_SQL`（兼容 `ShowSql`） | `lcms.show-sql` | LCMS 导航是否显示「SQL」tab：`Y/YES/1/TRUE` 显示，不配就隐藏（页面本身仍可直连，需口令） |
| `XGCP_PASSWORD` | `xgcp.password` | 选品后台 `/xgcp.html` **必填** |
| `DXT_USERNAME` / `DXT_PASSWORD` | `dxt.username/password` | DXT 商城账号（**yml 已无默认值**） |
| `FSG_USERNAME` / `FSG_PASSWORD` | `fsg.username/password` | FSG 商城账号（同上） |
| `ZDS_USERNAME` / `ZDS_PASSWORD` | `zds.username/password` | ZDS 商城账号（同上） |
| `BPS_USERNAME` / `BPS_PASSWORD` | `bps.username/password` | BPS 商城账号（同上） |
| `FSG_RID` / `ZDS_FROM_UID` | 同上两项的默认值 `147` / `w5g5wr74gn` | 一般不用改 |

⚠️ **三个口令已无默认值**（yml 里是 `${ROOM_ADMIN_KEY:}` 空默认），**必须**在 `start.sh` 里配非空值；不配或配成空串 → 后端一律拒绝登录（启动日志会 WARN 「未配置管理员口令（环境变量 ROOM_ADMIN_KEY）」）。

> **排查「口令错误」**：2026-11 起，口令校验失败会在 `app.log` 打 WARN 并**回显输入内容**：
> `管理员登录失败：输入口令=[你输入的]（长度=N，期望长度=M）`（房间管理 / 地址库 / 选品后台 / SQL 口令同理）。
> 线上实例（8101）的口令以**该实例目录下 `start.sh` 里的 `export ROOM_ADMIN_KEY=...`** 为准，两个实例可以不相同 —— 常见误输入是「拿本地口令去登录线上」或「多打了空格 / 全角字符」。
> ⚠️ 日志含明文口令，仅留服务器本机。

---

## 5. nginx：要追加什么

### 5.1 先选入口形式

| 方式 | 是否需要改 DNS | 是否需要动防火墙 | 访问地址 | 评价 |
| --- | --- | --- | --- | --- |
| **子域名** `xg.example.com` | 要（加一条 A 记录） | 不需要（80/443 已开） | `https://xg.example.com` | ✅ **推荐**，cookie 天然隔离 |
| **同域名不同端口** `example.com:8443` | 不需要 | 要放行 8443 | `https://example.com:8443` | 最快，但要改 `COOKIE` 名 |
| **子路径** `example.com/xg/` | — | — | — | ❌ **禁止**，见下 |

> **为什么不能用子路径**：本项目前端全是**根路径绝对地址** —— `common.js` 里 `API_BASE = '/api/lcms'`、导航 `href='/lcms/account.html'`、房间路由 `/{room}/zzz/...`、短链 `GET /1`。挂在 `/xg/` 下时这些请求会回到**主实例（8080）**去取数据，两个实例数据直接串在一起，比不隔离更糟。

### 5.2 方式一（推荐）：新建站点文件

nginx 的站点配置目录（apt 安装默认是 `/etc/nginx/sites-available/`，通过软链到 `sites-enabled/` 生效；本项目现网的站点文件真身在 `/home/hgp/nginx/default`，`/etc/nginx/sites-available/default` 指向它）。

**① 先写 HTTP 版本**（此时证书还不存在，写 `ssl_certificate` 会让 `nginx -t` 直接失败）：

```nginx
server {
    listen 80;
    server_name xg.example.com;

    # 本项目上传上限 500MB（application.yml），nginx 默认 1MB 会直接 413
    client_max_body_size 1024m;

    location / {
        proxy_pass http://127.0.0.1:8101;
        proxy_http_version 1.1;

        # 弱网/大图上传慢：后端 connection-timeout 是 1800s，nginx 侧不能只有 60s
        proxy_read_timeout 600s;
        proxy_send_timeout 600s;

        # 不要让 nginx 先把整个 body 收完落盘再转发
        proxy_request_buffering off;

        proxy_set_header Host              $host;
        proxy_set_header X-Real-IP         $remote_addr;
        proxy_set_header X-Forwarded-For   $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

**② 挂上去 + 校验 + 重载**：

```bash
sudo tee /etc/nginx/sites-available/xg > /dev/null <<'EOF'
（把上面那段 server { ... } 粘在这里）
EOF

sudo ln -sf /etc/nginx/sites-available/xg /etc/nginx/sites-enabled/xg
sudo nginx -t && sudo systemctl reload nginx
```

**③ 签证书**（certbot 会自动把配置改成 443 + 80→443 跳转）：

```bash
sudo certbot --nginx -d xg.example.com
```

签完后该文件大致变成：

```nginx
server {
    server_name xg.example.com;
    client_max_body_size 1024m;
    location / { proxy_pass http://127.0.0.1:8101; ... }

    listen 443 ssl;               # ← certbot 追加
    http2 on;
    ssl_certificate     /etc/letsencrypt/live/xg.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/xg.example.com/privkey.pem;
}

server {
    listen 80;
    server_name xg.example.com;
    return 301 https://$host$request_uri;   # ← certbot 追加
}
```

### 5.3 方式二：同域名不同端口（复用现有证书）

```nginx
server {
    listen 8443 ssl;
    server_name example.com;

    ssl_certificate     /etc/letsencrypt/live/example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/example.com/privkey.pem;

    client_max_body_size 1024m;

    location / {
        proxy_pass http://127.0.0.1:8101;
        proxy_http_version 1.1;
        proxy_read_timeout 600s;
        proxy_send_timeout 600s;
        proxy_request_buffering off;

        proxy_set_header Host              $host;
        proxy_set_header X-Real-IP         $remote_addr;
        proxy_set_header X-Forwarded-For   $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

配套要求：

1. 该实例启动时**必须**加 `--server.servlet.session.cookie.name=JSESSIONID_XG`（见 [§3](#3-startsh要改哪几行)）；
2. 云服务器防火墙/安全组放行 **TCP 8443**。

### 5.4 也可以"追加到已有站点文件末尾"

如果你的站点文件本身已在 `sites-enabled/` 里（本项目现网就是这种情况），可以**不新建文件**，直接把上面整块 `server { ... }` **追加到该文件末尾**：

```bash
# 先备份，再追加（文件的属主是你自己时不需要 sudo）
cp /home/hgp/nginx/default /home/hgp/nginx/default.bak.$(date +%s)
cat >> /home/hgp/nginx/default <<'EOF'
server {
    ...
}
EOF
sudo nginx -t && sudo systemctl reload nginx
```

⚠️ 只能追加**完整的 `server {}` 块**，不要插到别的 `server {}` 内部。

### 5.5 每行为什么必须这么写

| 指令 | 不改的后果 |
| --- | --- |
| `client_max_body_size 1024m` | 上传截图/入库留证图 **413**，前端只看到"上传失败" |
| `proxy_read_timeout / send_timeout 600s` | 默认 60s → 手机弱网传大图 **504** |
| `proxy_request_buffering off` | nginx 先把 500MB 收完落盘再转发，慢一倍且吃磁盘 |
| `proxy_set_header Host` | 后端拿到的 Host 变成 `127.0.0.1`，日志/跳转异常 |
| `X-Forwarded-For` / `X-Forwarded-Proto` | 后端日志里全是 `127.0.0.1`，且不知道原始协议是 https |
| `server_name` 必须精确 | 不匹配时会落到**默认 server 块**（通常是主站 8080），表现为"域名能开但数据是别人的" |

---

## 5.9 响应压缩（gzip，2026-11）

背景：`/lcms/order.html` 打开时一次拉 `/api/lcms/order/list`（约 **414 KB 明文**）。线上 5 Mbps 出网实测 **TTFB 只有 37 ms、传输要 ~580 ms** —— 慢在带宽，不在代码/数据库/图片。

现在压缩在 **Spring 侧**开启（`application.yml`）：

```yaml
server:
  compression:
    enabled: true
    min-response-size: 1024
    mime-types: application/json,application/javascript,text/css,text/html,text/plain,text/xml,application/xml
```

- 只压**响应体**，不改任何业务逻辑；客户端不支持 gzip 时自动跳过
- 列表/接口 JSON 由 414 KB → **约 35 KB**，静态 `style.css` 10.7 KB → 约 2.5 KB
- **nginx 不用再配 gzip**；如果以后在 nginx 里也开，**不要**加 `proxy_set_header Accept-Encoding ""`（会清掉客户端能力头，Spring 就不再压缩）；两边同时开也不会双压（响应已带 `Content-Encoding` 时 nginx 不再压）
- 验证：
  ```bash
  curl -s -H 'Accept-Encoding: gzip' -o /dev/null \
       -w '%{size_download}\n' https://域名/api/lcms/order/list    # 应约 35 KB，而不是 414 KB
  ```

---

## 6. 生效与验证

```bash
# 1) 配置已加载？能看到 xg 的 server_name 和 8101
sudo nginx -T | grep -E "server_name|listen|127\.0\.0\.1:8101" | head -30

# 2) 后端本身通不通（绕过 nginx）
curl -s -o /dev/null -w "backend=%{http_code}\n" http://127.0.0.1:8101/lcms/roomctrl.html

# 3) 经 nginx 通不通
curl -sk -o /dev/null -w "site=%{http_code}\n" https://xg.example.com/lcms/roomctrl.html

# 4) 两个实例互不影响（都应 200）
curl -sk -o /dev/null -w "main=%{http_code}\n" https://example.com/lcms/roomctrl.html

# 5) 两个进程在工作目录上确实不同
for p in $(pgrep -f createpic-0.1.0.jar); do echo "$p cwd=$(readlink /proc/$p/cwd)"; done
```

**判断"到底连到哪个实例"的土办法**：新实例是**空库**，`/{room}/zzz/file.html` 应显示 **0 个文件**；如果显示的是主站的旧文件，说明 nginx 还没把域名指到新端口。

---

## 7. 要不要带历史数据

| 目的 | 做法 |
| --- | --- |
| 给客户 / 独立环境（**推荐**） | 空目录启动 → 空库自动建表；之后在 `/lcms/roomctrl.html` 建房间、重新登录 4 个商城平台 |
| 要一份"带数据"的副本 | **不要热拷贝 `data/`**（SQLite 有 `-wal`/`-shm`，热拷贝会拿到不一致的库）。从 `data/backup/app.db.bak-*` 里挑最新一份复制成新实例的 `data/app.db` |

新实例首次上线还会缺这些，需要手工补：

- **房间**：`/lcms/roomctrl.html` 建房间，否则 `/{room}/zzz/*` 全 404（短链 `/1` 硬编码指向 `dhg` 房间）；
- **商城登录态**：`data/shangcheng/{dxt,fsg,zds,bps}/session.json` 是空的 → 取号报单会提示「平台未登录」；
- **口令**：`ROOM_ADMIN_KEY` / `LCMS_SQL_PASSWORD` / `XGCP_PASSWORD` 换成本实例自己的值。

---

## 8. 回滚

```bash
# 只删软链（配置文件留着，方便下次再挂）
sudo rm -f /etc/nginx/sites-enabled/xg
sudo nginx -t && sudo systemctl reload nginx
```

- 主站配置（`/home/hgp/nginx/default`）**全程不动**；
- 停某个实例：按完整路径 `pkill -f "/home/hgp/xg/createpic-0.1.0.jar"`，不会影响另一个。

---

## 9. 常见问题

| 现象 | 原因 / 处理 |
| --- | --- |
| 地址栏显示「**不安全**」但页面能打开 | 该域名**没有自己的证书**，nginx 落到了默认 server 块、借用了主站证书 → 域名不匹配。先加 `server_name` 块，再 `certbot --nginx -d 新域名` |
| 域名能打开，**数据是主站的** | 同上：没有匹配的 `server_name`，请求落到默认块 → `proxy_pass` 到了 8080 |
| `502 Bad Gateway` | 后端端口没起（`ss -lnt \| grep 8101`），或正在被 `start.sh` 重启，等 10 秒 |
| `413 Request Entity Too Large` | 没配 `client_max_body_size` |
| 上传到一半 `504` | `proxy_read_timeout/send_timeout` 太小 |
| 两个实例互相"抢登录" | 用了同域名不同端口但没改 `--server.servlet.session.cookie.name` |
| 外网打不开、本机 curl 正常 | 防火墙/安全组没放行端口（子域名方式则检查 DNS 是否生效） |
| 手机打开扫码页没反应 | 库管「实时扫/拍照」用 `getUserMedia`，**必须 HTTPS**（非安全上下文直接不可用）。不要用 `http://IP:端口` 交付 |
| `start.sh` 一跑，**另一个实例没了** | 脚本用的是短 jar 名匹配（`pkill -f "xxx.jar"`），改成完整路径匹配 |

---

## 10. 升级流程

```bash
# 1) 新包替换到两个目录（文件名保持一致）
cp /path/to/new/createpic-0.1.0.jar /home/hgp/createpic/
cp /path/to/new/createpic-0.1.0.jar /home/hgp/xg/

# 2) 各自重启（只会影响自己那个实例）
/home/hgp/createpic/start.sh
/home/hgp/xg/start.sh

# 3) 校验版本一致
md5sum /home/hgp/createpic/createpic-0.1.0.jar /home/hgp/xg/createpic-0.1.0.jar
```

> `application.yml` 里 4 家商城的账号密码已**去掉默认值**，升级后请确认两个 `start.sh` 都 export 了对应变量，否则取号会报「商城平台未登录/不可用」。
