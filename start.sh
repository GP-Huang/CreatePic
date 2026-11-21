#!/bin/bash
# 实例目录 + 端口 + 会话 Cookie 名：复制到别的目录时【只改下面这一行】
#   线上实例：APP=createpic PORT=8080 COOKIE=JSESSIONID
#   新实例  ：APP=xg       PORT=8101 COOKIE=JSESSIONID_XG
#   （COOKIE 必须不同：浏览器 Cookie 不区分端口，同域名不同端口共用一套 Cookie 会互相覆盖导致掉登录）
APP=createpic PORT=8080 COOKIE=JSESSIONID

DIR="/home/hgp/$APP"
JAR="$DIR/createpic-0.1.0.jar"

# 切到实例目录：data/ 和 app.log 都跟着工作目录走，不 cd 会写到别的目录去
cd "$DIR" || { echo "目录不存在：$DIR"; exit 1; }

# ==================== 环境变量（本文件含明文口令：只留在这台机器上，不要外发/提交公开仓库）====================
# 1) 三个入口口令（覆盖 application.yml 里的默认值）
export ROOM_ADMIN_KEY='hgp123456'          # 管理后台 /lcms/roomctrl.html（房间 / 地址库）
export LCMS_SQL_PASSWORD='hgp123456'       # SQL 页 /lcms/sql.html
export XGCP_PASSWORD='654321'              # 选品后台 /xgcp.html
export SHOW_SQL='Y'                        # LCMS 导航是否显示「SQL」入口（Y 显示；不配/其它值隐藏）

# 2) 四家商城平台账号（jar 内已无默认值，缺一个对应的商城就登录不了 → 取号报单会提示「平台未登录」）
export DXT_USERNAME='13155870330'
export DXT_PASSWORD='HMCLH123456'
export FSG_USERNAME='crmhgp'
export FSG_PASSWORD='HMCLH123456'
export ZDS_USERNAME='13155870330'
export ZDS_PASSWORD='HMCLH123456'
export BPS_USERNAME='2234567890'
export BPS_PASSWORD='123456'
# 注意：不要写成 export ROOM_ADMIN_KEY=''（空串不等于未设置），会导致管理口令永远校验失败
# ================================================================================================================

# 只按「完整 jar 路径」匹配进程，同一台机器跑多个实例（8080/8101）时互不影响
if pgrep -f "$JAR" > /dev/null 2>&1; then
    echo "$APP 正在运行，先关闭..."
    pkill -f "$JAR"
    # 等它真正退出（最多 15 秒），避免旧进程没退、新的又起来变成 2 个
    for i in $(seq 1 15); do pgrep -f "$JAR" > /dev/null || break; sleep 1; done
fi

# 启动 jar（后台运行）。日志统一由 log4j2 写到 app.log（追加、超 10MB 滚动）。
# 这里把控制台输出丢弃，绝不能用 > app.log，否则每次启动都会清空 app.log。
nohup java -jar "$JAR" --server.port=$PORT --server.servlet.session.cookie.name=$COOKIE --server.tomcat.connection-timeout=1800s > /dev/null 2>&1 &
echo "$APP 已启动（端口 $PORT，Cookie $COOKIE）"

# 验证是否启动成功
sleep 3
ps -ef | grep "$JAR" | grep -v grep

COUNT=$(ps -ef | grep "$JAR" | grep -v grep | wc -l)

if [ "$COUNT" -ge 1 ]; then
    echo "启动成功（java 进程数 $COUNT，端口 $PORT）"
else
    echo "启动失败，请查看 $DIR/app.log"
fi

