#!/bin/sh
# Щодня знімає копію бази, шифрує відкритим ключем і лише після успіху прибирає старі.
set -eu -o pipefail

case "${BACKUP_RECIPIENT:-}" in
    age1*) ;;
    *) echo "Задайте BACKUP_RECIPIENT (відкритий ключ age1...) у .env" >&2; sleep 60; exit 1 ;;
esac

# Таблиці створює застосунок: копія, знята раніше, була б порожньою
until [ -n "$(psql -Atc "SELECT to_regclass('public.app_user')" 2>/dev/null)" ]; do
    echo "Чекаю, доки застосунок створить таблиці"
    sleep 5
done

while true; do
    file="/backups/bchs-$(date -u +%Y%m%d-%H%M%S).dump.age"
    if pg_dump -Fc | age -r "$BACKUP_RECIPIENT" -o "$file.tmp"; then
        mv "$file.tmp" "$file"
        find /backups -name 'bchs-*.dump.age' -mtime "+${BACKUP_KEEP_DAYS:-30}" -delete
        echo "Копію створено: $file"
        sleep 86400
    else
        rm -f "$file.tmp"
        echo "ПОМИЛКА: копію не створено, повтор за 10 хвилин" >&2
        sleep 600
    fi
done
