# DPC — C11 «Поштомати»

Модуль курсу «Розподілені та паралельні обчислення». Сервер реалізовано на Java 21 та Spring Boot, збірка — Maven, збереження ресурсу й історії запитів — PostgreSQL.

## Поточний стан

У DPC ЛР1 реалізовано та локально перевірено обов'язкове ядро:

- О1.1 — приймання запитів на закладання, збереження станів і читання результату;
- О1.2 — bounded queue, `429 Too Many Requests`, `Retry-After` і перевірка затримки `/health` під навантаженням;
- О1.3 — фіксований пул обробників та паралельне виконання повільного виклику;
- О1.4 — захист спільного ресурсу та контрольований порівняльний дослід із синхронізацією й без неї.

У DPC ЛР2 реалізовано та перевірено обов'язкове ядро:

- О2.1 — паралельне чисельне інтегрування функції теми C11 через `POST /v1/compute`;
- О2.3 — вимірювання прискорення для 1, 2, 4 і 8 виконавців, профілювання JFR та повторний експеримент;
- О2.4 — порівняння спільної суми без синхронізації, зі `ReentrantLock` та локальних сум.

О1.5 та додаткові пункти ЛР2 у поточному звіті не заявляються.

## API

| Метод і маршрут | Призначення | Доступ |
|---|---|---|
| `GET /health` | Liveness-перевірка процесу | Без токена |
| `POST /v1/drop-offs` | Прийняти запит у чергу; `202 Accepted` | Bearer token |
| `GET /v1/drop-offs/{id}` | Отримати стан операції | Bearer token |
| `GET /v1/locker-cells/{lockerId}` | Отримати стан ресурсу та `invariant_ok` | Bearer token |
| `POST /v1/compute` | Синхронне чисельне інтегрування; повертає значення, еталон, похибку й час | Bearer token |

Локальний токен за замовчуванням: `dev-token`. Для всіх маршрутів `/v1` передавайте:

```http
Authorization: Bearer dev-token
```

OpenAPI-контракт розміщений у [`openapi.yaml`](openapi.yaml).

## Реалізація О1.1–О1.4 та вибраних пунктів ЛР2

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
| `src/main/java/com/parcellocker/dpc/api/ComputeController.java` | Синхронний маршрут `POST /v1/compute`, перевірка параметрів |
| `src/main/java/com/parcellocker/dpc/api/ComputeRequest.java`, `ComputeResponse.java` | DTO запиту й відповіді розрахунку |
| `src/main/java/com/parcellocker/dpc/compute/IntegrationFunction.java` | Функція C11 та аналітична первісна |
| `src/main/java/com/parcellocker/dpc/compute/IntegrationMethod.java` | Методи `midpoint`, `trapezoid`, `simpson` |
| `src/main/java/com/parcellocker/dpc/compute/IntegrationTask.java` | Обчислення призначеного діапазону індексів одним потоком |
| `src/main/java/com/parcellocker/dpc/compute/AccumulationMode.java`, `SharedAccumulator.java` | Режими накопичення суми для О2.4 |
| `src/main/java/com/parcellocker/dpc/service/ParallelIntegrationService.java` | Пул `ExecutorService`, розподіл частин та об'єднання результатів |
| `requests/lab2.http` | Ручні HTTP-перевірки О2.1 та О2.4 |
| `src/test/java/com/parcellocker/dpc/compute/` | Unit-тести чисельного розрахунку та режимів накопичення |
| `tools/benchmark-lab2.ps1` | Прогрів JVM, benchmark та статистика О2.3 |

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

## ЛР2 — паралельний чисельний розрахунок

### Математична модель

Для теми C11 використовується функція інтенсивності:

$$
\lambda(t)=A\,t(T-t),\qquad T=14,\quad A=1,
$$

на проміжку \([0,14]\). Отже, у реалізації \(\lambda(t)=t(14-t)\). Первісна:

$$
F(t)=\frac{14t^2}{2}-\frac{t^3}{3},
$$

а незалежне еталонне значення визначається як \(F(b)-F(a)\). Для повного проміжку:

$$
I_{ref}=F(14)-F(0)=\frac{1372}{3}\approx457.3333333333333.
$$

Значення `A=1` зафіксовано командою як параметр реалізації, оскільки числове значення коефіцієнта в картці теми не наведене.

### О2.1 — паралельне інтегрування

Розрахунок доступний через `POST /v1/compute`. Тіло запиту містить `a`, `b`, `n`, `workers`, `method`, `order`; для явного вибору режиму накопичення можна передати `accumulation_mode` (типово `local`). Підтримуються методи `midpoint`, `trapezoid`, `simpson`; для Сімпсона `n` має бути парним. Підтримувані значення `workers` — 1, 2, 4 і 8.

Розрахунок виконується пулом Java-потоків `ExecutorService` усередині однієї JVM. Це потоки, а не окремі процеси ОС. Кожний worker отримує напіввідкритий діапазон індексів `[from, to)`, обчислює локальний результат, після чого результати об'єднуються в порядку створення завдань. Для Сімпсона робочою одиницею є пара підінтервалів.

Відповідь API містить `value`, `reference`, абсолютну `error`, `wall_s`, `workers`, `n`, `method`, `order`, `accumulation_mode`, `a` та `b`. `wall_s` вимірюється через `System.nanoTime()` і охоплює створення пулу, подання завдань, обчислення й об'єднання результатів.

Перевірки виконано unit-тестами для трьох методів та `workers=1,2,4`; додатково після розширення benchmark перевіряється `workers=8`; окремо виконувалися HTTP-запити з IntelliJ IDEA HTTP Client. Теоретичні похибки для квадратичної функції на проміжку `[a,b]`:

- середні прямокутники: $|E|=|A|(b-a)^3/(12n^2)$$;
- трапеції: $|E|=|A|(b-a)^3/(6n^2)$;
- Сімпсон: математична похибка дорівнює нулю для цієї квадратичної функції за парного `n`; фактична `error` може містити похибку `double`.

### О2.4 — режими накопичення спільної суми

Параметр `accumulation_mode` підтримує:

- `shared_unsafe` — спільний `volatile double` без блокування; контрольований тест використовує `CyclicBarrier`, щоб усі workers прочитали початкове значення до першого запису та відтворили втрачені оновлення;
- `shared_locked` — спільна сума, кожне оновлення якої захищено `ReentrantLock`;
- `local` — кожний worker накопичує власну локальну суму, а головний потік об'єднує часткові результати.

`CyclicBarrier` у `shared_unsafe` є лише засобом контрольованого відтворення гонки в лабораторному експерименті, а не механізмом захисту. Режим `shared_unsafe` не призначений для штатного використання.

Проведений HTTP-дослід: `a=0`, `b=14`, `n=100000`, `workers=4`, `method=midpoint`, `order=sequential`.

| Режим | `value` | `error` | `wall_s`, с |
|---|---:|---:|---:|
| `shared_unsafe` | 159.33271156187527 | 298.0006217714581 | 0.0024143 |
| `shared_locked` | 457.33333335620256 | 2.286918743266142e-8 | 0.0043379 |
| `local` | 457.33333335620085 | 2.2867482130095595e-8 | 0.0005652 |

`reference` у трьох відповідях становив приблизно `457.33333333333337`. Незахищений режим продемонстрував втрату оновлень; обидва захищені режими дали результат у межах теоретичної похибки та похибки округлення. Час наведений з одного контрольного HTTP-розрахунку й не використовується як benchmark продуктивності.

### О2.3 — прискорення та профілювання

Апаратне середовище вимірювання: Intel Core i5-14500, 14 фізичних ядер, 20 логічних процесорів; `Runtime.getRuntime().availableProcessors()` повернув 20. Вимірювання виконувалися на `midpoint`, `accumulation_mode=local`; для кожного числа workers виконано 7 вимірювань. Перед основними вимірюваннями запускався прогрів JVM.

Перший набір вимірювань для 1, 2 і 4 workers:

| Workers | Вимірювань | Медіана, с | Мінімум, с | Максимум, с | Розкид, с |   $S_p$ |    $E_p$ |
|---:|---:|---:|---:|---:|---:|--------:|---------:|
| 1 | 7 | 1.661535 | 1.647620 | 1.685847 | 0.038228 |  1.0000 |   1.0000 |
| 2 | 7 | 0.850848 | 0.835591 | 0.863327 | 0.027736 |  1.9528 |   0.9764 |
| 4 | 7 | 0.452781 | 0.443632 | 0.471695 | 0.028063 |  3.6696 |   0.9174 |

Розширений набір, до якого додано 8 workers:

| Workers | Вимірювань | Медіана, с | Мінімум, с | Максимум, с | Розкид, с |   $S_p$ |    $E_p$ |
|---:|---:|---:|---:|---:|---:|--------:|---------:|
| 1 | 7 | 1.012139 | 0.998089 | 1.050277 | 0.052188 |  1.0000 |   1.0000 |
| 2 | 7 | 0.509498 | 0.504549 | 0.537463 | 0.032914 |  1.9865 |   0.9933 |
| 4 | 7 | 0.263316 | 0.261398 | 0.280839 | 0.019441 |  3.8438 |   0.9610 |
| 8 | 7 | 0.151458 | 0.148508 | 0.153329 | 0.004821 |  6.6826 |   0.8353 |

У другому наборі медіана для одного worker становила 1.012139 с, тобто перевищила вимогу 1 с; мінімальний окремий запуск становив 0.998089 с. Через близькість до межі результат слід трактувати як граничний; для запасу рекомендовано повторити вимірювання з більшим `n`. Значення `n` кожного запуску слід звіряти з параметром запуску та сирим CSV; зведена таблиця не містить цього поля.

Прискорення та ефективність обчислювалися за формулами:

$$
S_p=T_1/T_p,\qquad E_p=S_p/p.
$$

Профілювання JFR: у Flame Graph / Stack Trace метод `IntegrationTask.contributionAt(int)` мав 262 вибірки, або 67.5% показаних профільних вибірок у відповідному поданні. Це вказує, що основна частина sampled call stack під час обчислення проходила через обчислення внеску інтеграла; 67.5% не слід трактувати як точний відсоток загального CPU time. У зведенні JFR запис тривав 140 с; зареєстровано 393 події `jdk.ExecutionSample`, 79 `jdk.ThreadCPULoad`, 401 `jdk.ThreadPark` та 8 подій `jdk.GarbageCollection`.

Гіпотеза: оскільки профіль показав переважання обчислювого методу `contributionAt`, збільшення кількості workers із 4 до 8 може зменшити час виконання завдяки розподілу CPU-bound роботи між більшою кількістю потоків.

Розширений повторний експеримент без JFR підтвердив гіпотезу в межах цього набору вимірювань: медіана зменшилася з 0.263316 с для 4 workers до 0.151458 с для 8 workers. Це приблизно у 1.738 раза швидше, або на 42.5% менше часу. Прискорення відносно одного worker зросло до 6.6826; ефективність для 8 workers становила 0.8353 (83.53%). Водночас ефективність нижча, ніж для 4 workers (96.10%), що показує зростання накладних витрат/конкуренції при збільшенні паралелізму.

### Запуск і відтворення перевірок ЛР2

Усі команди нижче виконуються з кореня репозиторію `parcel_locker_system2`, якщо окремо не вказано інше. ЛР2 використовує той самий DPC API та PostgreSQL, що й ЛР1; окремий контейнер або база для обчислень не потрібні. Результат інтегрування не зберігається в PostgreSQL.

#### 1. Перевірка збірки та тестів

Перед запуском сервісу виконайте Maven-тести DPC:

```powershell
mvn -f .\dpc\pom.xml test
```

Команда компілює модуль DPC і запускає unit-тести, зокрема `ParallelIntegrationServiceTest` та `AccumulationModeTest`. Очікуваний підсумок — `BUILD SUCCESS`.

#### 2. Локальний запуск із IntelliJ IDEA

Локальний запуск використовується для розроблення, ручних HTTP-перевірок і профілювання JFR.

Спочатку запустіть PostgreSQL у Docker:

```powershell
docker compose up -d postgres
docker compose ps
```

Якщо контейнер DPC уже працює та займає порт `8000`, зупиніть його:

```powershell
docker compose stop dpc
```

В IntelliJ IDEA відкрийте `dpc/src/main/java/com/parcellocker/dpc/DpcApplication.java` і запустіть `DpcApplication`. Локальні параметри підключення до PostgreSQL та порт API задані в `dpc/src/main/resources/application.properties`: база `dpc` доступна на `localhost:5433`, API — на `http://localhost:8000`. Міграції Flyway застосовуються під час старту Spring Boot.

Перевірте працездатність сервісу:

```powershell
curl.exe -i http://localhost:8000/health
```

Для запитів `/v1` локально використовується токен `dev-token`:

```http
Authorization: Bearer dev-token
```

#### 3. Альтернативний запуск DPC у Docker

Для запуску всього DPC-сервісу в контейнері (наприклад, для фінальної перевірки середовища Compose) виконайте з кореня репозиторію:

```powershell
docker compose up -d --build postgres dpc
docker compose ps
docker compose logs -f dpc
```

Перевірка API:

```powershell
curl.exe -i http://localhost:8000/health
```

Після завершення перегляду логів натисніть `Ctrl+C`; це не зупиняє контейнер. Для зупинки DPC:

```powershell
docker compose stop dpc
```

Не запускайте одночасно локальний `DpcApplication` та контейнер `dpc`, оскільки обидва використовують порт `8000`.

#### 4. Ручна перевірка О2.1 та О2.4 через HTTP Client

В IntelliJ IDEA відкрийте `dpc/requests/lab2.http`. У файлі налаштовані `baseUrl=http://localhost:8000` і локальний токен `dev-token`. Запускайте потрібні блоки кнопкою із зеленою стрілкою біля запиту.

Для О2.1 перевіряються:

- `midpoint`, `trapezoid` і `simpson`;
- однакові межі `a`, `b`, однакове `n` та `order=sequential`;
- кількість виконавців 1, 2 і 4; після розширення реалізації також 8;
- відповідність `value` незалежному `reference` та очікуваній похибці;
- відхилення непарного `n` для методу Сімпсона з HTTP `400`.

Приклад запиту:

```http
POST http://localhost:8000/v1/compute
Authorization: Bearer dev-token
Content-Type: application/json

{
  "a": 0,
  "b": 14,
  "n": 100000,
  "workers": 4,
  "method": "midpoint",
  "order": "sequential",
  "accumulation_mode": "local"
}
```

Для О2.4 виконайте три запити з однаковими `a`, `b`, `n`, `workers`, `method` та `order`, змінюючи лише `accumulation_mode`:

- `shared_unsafe` — контрольована демонстрація втрати оновлень;
- `shared_locked` — спільна сума з `ReentrantLock`;
- `local` — локальні суми з об'єднанням наприкінці.

Очікується, що `shared_locked` і `local` відповідають еталону в межах похибки чисельного методу та округлення, а `shared_unsafe` у контрольованому сценарії демонструє помітне відхилення. `shared_unsafe` є лише навчальним режимом і не призначений для робочого використання.

#### 5. Відтворення benchmark О2.3

Benchmark запускається PowerShell-скриптом `tools/benchmark-lab2.ps1`. Він звертається до вже запущеного DPC API, прогріває JVM, надсилає запити з режимом `accumulation_mode=local`, перевіряє точність кожної відповіді та зберігає сирі вимірювання і зведену статистику.

Розширений варіант скрипту налаштовано на `workers=1,2,4,8`. Запуск із параметрами розширеного експерименту:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\benchmark-lab2.ps1 -N 300000000 -Repetitions 7 -WarmupRuns 3
```

Параметри:

| Параметр | Значення | Призначення |
|---|---:|---|
| `-N` | `300000000` | Кількість частин інтегрування |
| `-Repetitions` | `7` | Кількість вимірювань для кожного числа workers |
| `-WarmupRuns` | `3` | Кількість прогрівальних раундів JVM |
| `-Method` | `midpoint` | Чисельний метод за замовчуванням |

Перший набір вимірювань для 1, 2 і 4 workers був збережений до розширення скрипту у `benchmark-raw.csv` та `benchmark-summary.csv`. Для повторного експерименту з 1, 2, 4 і 8 workers скрипт використовував імена `benchmark-extended-raw.csv` та `benchmark-extended-summary.csv`. Якщо змінюється `n`, це значення має бути однаковим для всіх workers у межах одного набору та зафіксованим у сирому CSV.

У зведеному CSV наведені медіана, мінімум, максимум і розкид часу, а також прискорення та ефективність. Для розширеного набору отримані результати наведені в [`../results/dpc-lab2/o2-3-speedup.md`](../results/dpc-lab2/o2-3-speedup.md).

#### 6. Профілювання JFR для О2.3

Профілювання виконується для локально запущеного `DpcApplication`, а не для контейнера. В IntelliJ IDEA відкрийте **Run → Edit Configurations → DpcApplication** і додайте до **VM Options**:

```text
-XX:StartFlightRecording=filename=results/dpc-lab2/baseline-4.jfr,settings=profile,dumponexit=true
```

У полі **Working directory** має бути корінь репозиторію (`$PROJECT_DIR$`). Запустіть застосунок, виконайте обчислювальні HTTP-запити через `dpc/requests/lab2.http` або benchmark-запити для 1 та 4 workers, після чого штатно зупиніть процес кнопкою **Stop** у IntelliJ IDEA. Запис збережеться у `results/dpc-lab2/baseline-4.jfr`.

Зведення запису та вибіркові події можна переглянути командами з кореня репозиторію:

```powershell
jfr summary .\results\dpc-lab2\baseline-4.jfr
jfr print --events jdk.ExecutionSample,jdk.ThreadCPULoad,jdk.ThreadPark .\results\dpc-lab2\baseline-4.jfr
```

Для графічного аналізу відкрийте `.jfr` у Java Mission Control та перегляньте Method Profiling / Flame Graph, Thread Activity, CPU Usage і Lock/Thread Park події. Фінальні benchmark-вимірювання виконуються без JFR, оскільки профілювання додає накладні витрати.

#### 7. Параметри та артефакти результатів

Параметр `n` задає обсяг роботи. Для початкового і розширеного наборів він має бути незмінним між порівнюваними `workers`. Файл `checks.yaml` містить `dpc.compute.bench_n`, який має відповідати `n`, погодженому для перевірки викладачем; це налаштування checker, а не команда запуску локального benchmark.

У `results/dpc-lab2/` зберігаються звітні Markdown-файли, сирі й зведені CSV та запис JFR. Після запуску скриптів переконайтеся, що CSV і `.jfr` збережені, перш ніж переносити результати в інший клон репозиторію.

Усі три пункти О2.1, О2.3 та О2.4 є ядром ЛР2, тому їх не додають до `dpc.items` у `checks.yaml`. Секція `dpc.compute` задає параметри, потрібні викладацькому checker: допуск, контрольне `n` і параметр/значення режимів накопичення.

## Результати та звіти

Підсумкові протоколи розміщено в [`../results/dpc-lab1/`](../results/dpc-lab1/) та [`../results/dpc-lab2/`](../results/dpc-lab2/).

## Межі реалізованого захисту

`ReentrantLock` захищає конкурентні потоки одного екземпляра DPC. Він не є розподіленим блокуванням між кількома контейнерами. Якщо DPC буде масштабовано на кілька екземплярів, для спільного ресурсу потрібен міжпроцесний механізм синхронізації на рівні PostgreSQL або інший розподілений механізм.
