#!/bin/sh
# 传入模式、后端可执行 JAR、完整用户工作区根目录。数据库连接从环境注入。
set -eu
[ "$#" -eq 3 ] || { echo 'usage: migrate-session-catalog.sh check|apply|verify|repair APP_JAR CHAT_WORKSPACE' >&2; exit 2; }
case "$1" in check|apply|verify|repair) ;; *) exit 2 ;; esac
: "${CATALOG_JDBC_URL:?}" "${CATALOG_DB_USER:?}" "${CATALOG_DB_PASSWORD?}"
exec java -Dloader.main=com.beyondzy.demo.session.SessionCatalogMigration -cp "$2" org.springframework.boot.loader.launch.PropertiesLauncher "$1" "$3"
