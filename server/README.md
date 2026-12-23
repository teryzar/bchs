# bchs-server

Перший етап переходу з Excel на базу даних: схема PostgreSQL та імпорт наявних файлів.
Є також формування звітів із бази. У вебінтерфейсі: щоденне заповнення, особовий склад, переведення й придання, номери та формування звітів, користувачі й довідник позицій.

## Розгортання на сервері (Linux)

Потрібні Docker з плагіном Compose. Усі команди виконуються з теки `server`.

**1. Налаштування.** `cp .env.example .env`, потім `chmod 600 .env` і заповніть його.

**2. Ключ для копій.** Виконайте на іншому комп'ютері або перенесіть результат і нічого не лишайте на сервері:

    docker compose run --rm --no-deps --entrypoint age-keygen backup

Рядок `public key` впишіть у `BACKUP_RECIPIENT`. Увесь вивід (із закритим ключем) збережіть
на окремому носії в сейфі. Без нього копії відновити неможливо.

**3. Запуск.**

    docker compose up -d --build db app proxy backup

**4. Сертифікат.** Заберіть кореневий сертифікат і встановіть його на кожен комп'ютер
операторів у «Довірені кореневі центри сертифікації»:

    docker compose cp proxy:/data/caddy/pki/authorities/local/root.crt ./bchs-root.crt

Після цього застосунок відкривається за адресою `https://<BCHS_HOST>`.

**5. Перший вхід.** Створіть операторів, а `BCHS_ADMIN_PASSWORD` приберіть з `.env`
і виконайте `docker compose up -d app`. Адміністратор не бачить особовий склад; якщо одній
людині потрібне і те, й інше, дайте їй обидві ролі.

### Сервер без інтернету

Зберіть образи на комп'ютері з інтернетом і тією ж архітектурою процесора:

    docker compose --profile import build
    docker pull postgres:18-alpine
    docker pull caddy:2-alpine
    docker save -o bchs-images.tar $(docker compose --profile import config --images)

На сервері: `docker load -i bchs-images.tar`, далі запуск без `--build`.

### Копії та відновлення

Копія створюється під час запуску і далі раз на добу, старші за 30 днів видаляються.
`docker compose ps` показує `unhealthy`, якщо свіжої копії немає: перевіряйте це регулярно.
Теку копій переносьте також на носій поза сервером.

Відновлення **замінює всі поточні дані** (замініть шлях до ключа та назву файлу):

    docker compose stop app
    docker compose run --rm -v /шлях/до/ключа:/key.txt:ro --entrypoint restore.sh backup /backups/ФАЙЛ.dump.age
    docker compose start app

Перевірте відновлення на тестовій машині до того, як копії знадобляться.

### Що налаштувати в самій системі

- Шифрування диска (LUKS): у базі й у `.env` немає власного шифрування.
- Доступ по SSH лише за ключем.
- Docker обходить правила `ufw`: відкриті порти 80 і 443 обмежуйте на рівні мережі або ланцюжка `DOCKER-USER`.
- Вхід блокується на 15 хвилин після 5 невдалих спроб з однієї адреси під одним логіном.

## Імпорт

1. Скопіюйте `.env.example` у `.env` і задайте `DB_PASSWORD`.
2. Покладіть у `import/`: `1.xlsx`, `numbers.xlsx`, `positions70.txt`, `commanders.txt`.
3. Перевірка без запису (список спірних рядків з'явиться в `import/import-issues.txt`):

       docker compose run --build --rm import

4. Виправте Excel і запишіть у порожню базу:

       docker compose run --rm import --import.apply=true

`import-issues.txt` містить ПІБ: поводьтеся з ним так само, як із вихідними файлами.

## Звіти

    docker compose run --build --rm report --report.from=2026-12-01 --report.to=2026-12-03

Файли з'являться в `out/`: `дд.мм.рррр.txt` і по одному `дд.мм.рррр_підрозділ.json`.
Копія кожного файлу зберігається в таблиці `generated_report`.

## Тести

    mvn verify

Потрібен запущений Docker.
