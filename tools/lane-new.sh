#!/bin/sh
# 新建一条并行「车道」：独立 worktree + 补齐构建前置物。
#
# 背景：多条流水线同时改同一工作区会互相踩踏（KSP 缓存 corruption、gradlew --stop 互杀
# daemon）。并行成立的四个条件是：各自 worktree、各自 --no-daemon、谁都不许 gradlew --stop、
# 文件所有权不重叠。这个脚本只负责第 1 条，并顺手补上 worktree 不携带的两样东西：
#   - local.properties（被 gitignore，缺了报 SDK location not found）
#   - tools/apk-local-maven 下的二进制产物（.aar 未跟踪，缺了报 Could not find ...jar）
#
# 用法： tools/lane-new.sh <名字> [起始提交]
#         → 创建 ../wt-<名字>，分支 lane/<名字>
#
# 构建（在车道目录里）： sh gradlew :app:testDebugUnitTest --offline --continue --no-daemon
set -eu

name="${1:?用法: tools/lane-new.sh <名字> [起始提交]}"
name="${name#lane/}"   # 允许传 lane/xxx，避免生成 wt-lane/xxx 这种嵌套路径
from="${2:-HEAD}"
root=$(git rev-parse --show-toplevel)
main=$(cd "$root" && pwd)
lane="$main/../wt-$name"

if [ -e "$lane" ]; then
    echo "车道已存在：$lane" >&2
    exit 1
fi

git -C "$main" worktree add "$lane" -b "lane/$name" "$from"
cp "$main/local.properties" "$lane/local.properties"
mkdir -p "$lane/tools/apk-local-maven"
# cp -ru 会漏掉 .gitignore 里被忽略的 *.aar（BlurView-version-4.0.0.aar 48,618 B），
# 少了它 --offline 构建直接 "Could not find BlurView-version-4.0.0.jar"。用 -a 整目录镜像。
cp -a "$main/tools/apk-local-maven/." "$lane/tools/apk-local-maven/"

echo "车道就绪：$lane（分支 lane/$name，基于 $from）"
echo "构建： cd \"$lane\" && export JAVA_HOME=... && sh gradlew :app:testDebugUnitTest --offline --continue --no-daemon"
