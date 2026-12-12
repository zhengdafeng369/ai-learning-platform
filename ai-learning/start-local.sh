#!/bin/bash
# 本地开发一键启动脚本
# 用法: ./start-local.sh
# 作用: 加载 .env 中的密钥，然后启动 Java 后端
cd "$(dirname "$0")"

# 加载 .env（密钥不提交 git）
if [ -f .env ]; then
  set -a
  . ./.env
  set +a
  echo "✅ 已加载 .env (JWT_SECRET=${JWT_SECRET:0:12}... AES_SECRET_KEY=${AES_SECRET_KEY:0:12}...)"
else
  echo "⚠️ .env 不存在，请先创建（参考 README 或运行 openssl rand -hex 64 生成密钥）"
  exit 1
fi

echo "🚀 启动 Java 后端 (8080)..."
./mvnw spring-boot:run
