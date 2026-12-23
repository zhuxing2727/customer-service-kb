#!/bin/sh
set -eu
if [ "${1:-}" = "setup" ]; then
  exec java -Dloader.main=com.zhuxing.cskb.boot.deployment.LocalDatabaseSetup -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher
fi
export CSKB_APPROVED_MODEL_CATALOG="$(cat /config/catalog.json)"
export CURSOR_HMAC_KEY="$(cat /config/cursor.key)"
exec java -XX:MaxRAMPercentage=70 -jar /app/app.jar
