#!/bin/sh
# restore.sh /backups/файл.dump.age  (закритий ключ змонтований у /key.txt)
set -eu -o pipefail

[ $# -eq 1 ] && [ -f "$1" ] || { echo "Вкажіть файл копії" >&2; exit 1; }
[ -f /key.txt ] || { echo "Змонтуйте закритий ключ у /key.txt" >&2; exit 1; }

# Спершу розшифрувати повністю: пошкоджений файл не має зачепити базу
dump=$(mktemp)
trap 'rm -f "$dump"' EXIT
age -d -i /key.txt -o "$dump" "$1"
pg_restore -l "$dump" | grep -q 'TABLE DATA public app_user ' \
    || { echo "У копії немає таблиць застосунку, базу не змінено" >&2; exit 1; }
# Схема пересоздається цілком, в одній транзакції
{
    echo "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"
    pg_restore --no-owner -f - "$dump"
} | psql -q -v ON_ERROR_STOP=1 --single-transaction > /dev/null
echo "Відновлено з $1"
