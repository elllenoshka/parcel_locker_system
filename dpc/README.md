# DPC — C11 «Поштомати»

Модуль курсу «Розподілені та паралельні обчислення». Сервер реалізовано на Java 21 та Spring Boot, збірка — Maven, збереження ресурсу й історії запитів — PostgreSQL.

## Поточний стан

У DPC ЛР1 реалізовано та локально перевірено обов'язкове ядро:

- О1.1 — приймання запитів на закладання, збереження станів і читання результату;
- О1.2 — bounded queue, `429 Too Many Requests`, `Retry-After` і перевірка затримки `/health` під навантаженням;
- О1.3 — фіксований пул обробників та паралельне виконання повільного виклику;
- О1.4 — захист спільного ресурсу та контрольований порівняльний дослід із синхронізацією й без неї.

О1.5 у поточному звіті не заявляється.

## API

| Метод і маршрут | Призначення | Доступ |
|---|---|---|
| `GET /health` | Liveness-перевірка процесу | Без токена |
| `POST /v1/drop-offs` | Прийняти запит у чергу; `202 Accepted` | Bearer token |
| `GET /v1/drop-offs/{id}` | Отримати стан операції | Bearer token |
| `GET /v1/locker-cells/{lockerId}` | Отримати стан ресурсу та `invariant_ok` | Bearer token |

Локальний токен за замовчуванням: `dev-token`. Для всіх маршрутів `/v1` передавайте:

```http
Authorization: Bearer dev-token
```

OpenAPI-контракт розміщений у [`openapi.yaml`](openapi.yaml).

## Реалізація О1.1–О1.4

| Файл | Відповідальність |
|---|---|
| `src/main/java/com/parcellocker/dpc/api/DropOffController.java` | Приймання запитів, перевірка вхідних даних, `202`, `429` |
| `src/main/java/com/parcellocker/dpc/api/LockerCellController.java` | Стан комірок і перевірка інваріанта |
| `src/main/java/com/parcellocker/dpc/service/DropOffQueue.java` | Обмежена черга та фіксована кількість workers |
| `src/main/java/com/parcellocker/dpc/service/DropOffProcessor.java` | Повільний виклик 200–600 мс і передавання до розподільника |
| `src/main/java/com/parcellocker/dpc/service/CellAllocator.java` | Критична секція, перевірка вільного місця та його зайняття |
| `src/main/java/com/parcellocker/dpc/repository/DropOffRepository.java` | Збереження запитів та їхніх станів |
| `src/main/java/com/parcellocker/dpc/repository/LockerCellRepository.java` | Читання та оновлення лічильника комірок |
| `src/main/resources/db/migration/` | Версійні міграції Flyway |
| `requests/lab1.http` | Ручні HTTP-перевірки О1.1 |

### Інваріант ресурсу

Для кожного поштомата та розміру комірок:

```text
0 <= used <= total
used == count(drop_offs where state = 'done')
```

Поле `invariant_ok` у відповіді `GET /v1/locker-cells/{lockerId}` показує, чи виконуються обидві умови.

## Запуск

Команди виконуються з кореня репозиторію, а не з каталогу `dpc/`.

```powershell
docker compose up -d --build postgres dpc
docker compose ps
docker compose logs -f dpc
```

Відкрити `http://localhost:8000/health` або виконати:

```powershell
curl.exe -i http://localhost:8000/health
```

Перевірити тестовий ресурс для викладацького checker:

```powershell
curl.exe -i -H "Authorization: Bearer dev-token" http://localhost:8000/v1/locker-cells/locker-check
```

Зупинити DPC:

```powershell
docker compose stop dpc
```

## Конфігурація

У кореневому `.env` задаються параметри, які Compose передає сервісу DPC:

```dotenv
QUEUE_CAPACITY=50
WORKERS=4
RESOURCE_MODE=locked
RESOURCE_RACE_DELAY_MS=0
```

| Змінна | Призначення | Штатне значення |
|---|---|---:|
| `QUEUE_CAPACITY` | Максимальна кількість запитів, що очікують у черзі | `50` |
| `WORKERS` | Кількість потоків-обробників | `4` |
| `RESOURCE_MODE` | Режим захисту ресурсу: `locked` або `unprotected` | `locked` |
| `RESOURCE_RACE_DELAY_MS` | Тестова затримка між читанням і зміною ресурсу в режимі `unprotected` | `0` |

`unprotected` і ненульова `RESOURCE_RACE_DELAY_MS` потрібні лише для відтворення race condition під час О1.4. Не залишайте їх у штатному запуску.

## Перевірки

### О1.1 — приймання запитів

В IntelliJ IDEA відкрити `requests/lab1.http` і запускати HTTP-блоки послідовно. Перевіряються `GET /health`, авторизація, стан ресурсу, створення запиту, повторення з тим самим `drop_id`, читання стану, невідомий поштомат і неправильний розмір.

### О1.2 — обмежена черга й перевантаження

Конфігурація:

```dotenv
QUEUE_CAPACITY=5
WORKERS=1
```

Перезапустити DPC:

```powershell
docker compose up -d --build --force-recreate dpc
```

Запустити навантаження з кореня репозиторію:

```powershell
py -3 .\tools\dpc_lab1_load_test.py --count 120 --concurrency 80 --queue-capacity 5 --workers 1 --expect-overload
```

Фактичний результат проведеного досліду:

| Показник | Результат |
|---|---:|
| Кількість запитів | 120 |
| HTTP 202 | 6 |
| HTTP 429 | 114 |
| `Retry-After` серед відповідей 429 | Присутній у всіх |
| Кінцевий стан прийнятих запитів | `done`: 6 |
| Успішні вибірки `/health` | 76 |
| Помилки `/health` | 0 |
| p50 `/health` | 3.12 мс |
| p95 `/health` | 17.69 мс |
| p99 `/health` | 37.70 мс |
| Межа p95 | 100 мс — виконано |

### О1.3 — пул обробників

Конфігурація:

```dotenv
QUEUE_CAPACITY=50
WORKERS=4
```

Перезапустити DPC і запустити тест:

```powershell
docker compose up -d --build --force-recreate dpc
py -3 .\tools\dpc_lab1_load_test.py --count 40 --concurrency 40 --queue-capacity 50 --workers 4 --expect-all-accepted
```

Дослід виконано успішно. Перевіряється запуск чотирьох workers, паралельне оброблення запитів та перехід прийнятих запитів у кінцеві стани. Діагностичні повідомлення workers переглядаються командою:

```powershell
docker compose logs --since=5m dpc | Select-String "DPC_WORKER_BEGIN|DPC_WORKER_END"
```

Повільний виклик у `DropOffProcessor` має тривалість 200–600 мс. Він виконується до виклику `CellAllocator`, тобто поза критичною секцією.

### О1.4 — захист спільного ресурсу

Для досліду використовується окремий поштомат `locker-race`: одна комірка M, `total=1`, `used=0`. Перед кожним повтором видаліть попередні тестові запити та відновіть початковий стан:

```powershell
docker compose exec postgres psql -U app -d dpc -c "DELETE FROM drop_offs WHERE locker_id = 'locker-race' AND size = 'M'; INSERT INTO locker_cells (locker_id, size, total, used) VALUES ('locker-race', 'M', 1, 0) ON CONFLICT (locker_id, size) DO UPDATE SET total = 1, used = 0;"
```

**Дослід A — без синхронізації:**

`.env`:

```dotenv
QUEUE_CAPACITY=20
WORKERS=4
RESOURCE_MODE=unprotected
RESOURCE_RACE_DELAY_MS=1000
```

Перезапустити контейнер і виконати:

```powershell
docker compose up -d --build --force-recreate dpc
py -3 .\tools\dpc_o14_race_test.py --expect unprotected
```

Фактичний результат: обидва POST отримали 202, обидві операції завершилися зі станом `done`; `total=1`, `used=1`, `done=2`, `invariant_ok=false`.

**Дослід B — із синхронізацією:**

`.env`:

```dotenv
QUEUE_CAPACITY=20
WORKERS=4
RESOURCE_MODE=locked
RESOURCE_RACE_DELAY_MS=0
```

Відновити початкові тестові дані тією самою SQL-командою, перезапустити контейнер і виконати:

```powershell
docker compose up -d --build --force-recreate dpc
py -3 .\tools\dpc_o14_race_test.py --expect locked
```

Фактичний результат: обидва POST отримали 202; одна операція завершилася `done`, друга — `rejected`; `total=1`, `used=1`, `done=1`, `invariant_ok=true`.

Під час аналізу логів:

```powershell
docker compose logs --since=5m dpc | Select-String "CELL_ALLOCATOR"
```

У незахищеному режимі обидва потоки прочитали `used=0`, `total=1`. У захищеному режимі другий потік перевірив уже оновлене значення `used=1` і відхилив зайве закладання.

Після завершення досліду повернути штатний режим:

```dotenv
RESOURCE_MODE=locked
RESOURCE_RACE_DELAY_MS=0
```

## Результати та звіти

Підсумкові протоколи розміщено в [`../results/dpc-lr1/`](../results/dpc-lr1/).

## Межі реалізованого захисту

`ReentrantLock` захищає конкурентні потоки одного екземпляра DPC. Він не є розподіленим блокуванням між кількома контейнерами. Якщо DPC буде масштабовано на кілька екземплярів, для спільного ресурсу потрібен міжпроцесний механізм синхронізації на рівні PostgreSQL або інший розподілений механізм.
