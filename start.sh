#!/bin/bash

if pgrep -f "createpic-0.1.0.jar" > /dev/null 2>&1; then
    echo "createpic 正在运行，先关闭..."
    pkill -f "createpic-0.1.0.jar"
    # 等它真正退出（最多 15 秒），避免旧进程没退、新的又起来变成 2 个
    for i in $(seq 1 15); do pgrep -f "createpic-0.1.0.jar" > /dev/null || break; sleep 1; done
fi

# 启动 jar（后台运行）。日志统一由 log4j2 写到 app.log（追加、超 10MB 滚动）。
# 这里把控制台输出丢弃，绝不能用 > app.log，否则每次启动都会清空 app.log。
nohup java -jar /home/hgp/createpic/createpic-0.1.0.jar --server.tomcat.connection-timeout=1800s > /dev/null 2>&1 &
echo "createpic 已启动"

# 验证是否启动成功
sleep 3
ps -ef | grep createpic | grep -v grep

COUNT=$(ps -ef | grep createpic | grep -v grep | wc -l)

if [ "$COUNT" -ge 1 ]; then
    echo "启动成功（java 进程数 $COUNT）"
else
    echo "启动失败，请查看 app.log"
fi

