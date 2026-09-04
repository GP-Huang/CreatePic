#!/bin/bash

if pgrep -f "createpic-0.1.0.jar" > /dev/null 2>&1; then
    echo "createpic 正在运行，先关闭..."
    pkill -f "createpic-0.1.0.jar"
    sleep 2
fi

# 启动 jar（后台运行，日志写 app.log）
nohup java -jar /home/hgp/createpic/createpic-0.1.0.jar > app.log 2>&1 &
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

