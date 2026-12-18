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
| `POST /v1/compute` | Синхронне чисельне інтегрування; повертає `{id, state, result}`, де в `result` — значення, еталон, похибка й час | Bearer token |
| `GET /v1/compute/{id}` | Результат раніше виконаного розрахунку | Bearer token |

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
| `src/main/java/com/parcellocker/dpc/api/ComputeController.java` | Синхронний маршрут `POST /v1/compute`, `GET /v1/compute/{id}`, перевірка параметрів |
| `src/main/java/com/parcellocker/dpc/api/ComputeRequest.java`, `ComputeJobResponse.java`, `ComputeResponse.java` | DTO запиту, обгортки відповіді `{id, state, result}` і її вмісту |
| `src/main/java/com/parcellocker/dpc/compute/IntegrationFunction.java` | Функція C11 та аналітична первісна |
| `src/main/java/com/parcellocker/dpc/compute/IntegrationMethod.java` | Методи `midpoint`, `trapezoid`, `simpson` |
| `src/main/java/com/parcellocker/dpc/compute/IntegrationTask.java` | Обчислення призначеного діапазону індексів одним потоком |
| `src/main/java/com/parcellocker/dpc/compute/AccumulationMode.java`, `SharedAccumulator.java` | Режими накопичення суми для О2.4 |
| `src/main/java/com/parcellocker/dpc/service/ParallelIntegrationService.java` | Пул `ExecutorService`, розподіл частин та об'єднання результатів |
| `requests/lab2.http` | Ручні HTTP-перевірки О2.1 та О2.4 |
| `src/test/java/com/parcellocker/dpc/compute/` | Unit-тести чисельного розрахунку та режимів накопичення |
| `tools/benchmark-lab2.ps1` | Прогрів JVM, benchmark та статистика О2.3 |
| `tools/check_lab2.py` | Самоперевірка О2.1, О2.3 та О2.4 за зовнішнім API перед здачею |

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

Розрахунок доступний через `POST /v1/compute`. Обов'язкові поля тіла запиту — `a`, `b`, `n`, `workers` (`b > a`). Необов'язкові: `method` (типово `midpoint`), `order` (типово `forward`) та `accumulation_mode` (типово `local`). Підтримуються методи `midpoint`, `trapezoid`, `simpson`; для Сімпсона `n` має бути парним. Підтримувані значення `workers` — 1, 2, 4 і 8. Значення `order`: `forward` (синонім `sequential`) — сумування від початку діапазону до кінця, `reverse` — у зворотному порядку.

Розрахунок виконується пулом Java-потоків `ExecutorService` усередині однієї JVM. Це потоки, а не окремі процеси ОС. Кожний worker отримує напіввідкритий діапазон індексів `[from, to)`, обчислює локальний результат, після чого результати об'єднуються в порядку створення завдань (за `order=reverse` — у зворотному). Для Сімпсона робочою одиницею є пара підінтервалів.

Схема розрахунку:

```text
POST /v1/compute
   │ 1. перевірка тіла запиту                                    (послідовно)
   ▼
 2. створення пулу з `workers` потоків, поділ індексів [0, N)
    на неперетинні діапазони [from, to)                           (послідовно)
   │
   ├─► worker 1: Σ по [from₁, to₁) ─┐
   ├─► worker 2: Σ по [from₂, to₂) ─┤  паралельно
   └─► worker p: Σ по [fromₚ, toₚ) ─┘
                                    ▼
 3. очікування Future, додавання локальних сум  S = ΣSₖ            (послідовно)
 4. value = S·h (Сімпсон: S·h/3); reference = F(b) − F(a);
    error = |value − reference|                                   (послідовно)
   ▼
 {id, state: "done", result: {...}}
```

Паралельною є лише фаза сумування. Послідовна частина: перевірка вхідних даних, створення пулу й подання завдань, об'єднання сум, множення на крок, обчислення еталона та формування відповіді.

Відповідь API має вигляд `{id, state, result}`. У `result` лежать `value`, `reference`, абсолютна `error`, `wall_s`, `workers`, `n`, `method`, `order`, `accumulation_mode`, `a` та `b`. `wall_s` вимірюється через `System.nanoTime()` і охоплює створення пулу, подання завдань, обчислення й об'єднання результатів. Передавання даних між потоками відсутнє, бо потоки однієї JVM працюють зі спільною пам'яттю; HTTP та JSON у `wall_s` не входять.

Допуск — відносна похибка `1e-6` (`dpc.compute.tolerance` у `checks.yaml`). Перевірка `python tools/check_lab2.py` для `midpoint`, `n = 1 000 000` дала відносну похибку 5.09·10⁻¹³ для 1 worker, 5.17·10⁻¹³ для 2 і 5.05·10⁻¹³ для 4.

Перевірки виконано unit-тестами для трьох методів та `workers=1,2,4`; додатково після розширення benchmark перевіряється `workers=8`; окремо виконувалися HTTP-запити з IntelliJ IDEA HTTP Client і самоперевірка `tools/check_lab2.py`. Теоретичні похибки для квадратичної функції на проміжку `[a,b]`:

- середні прямокутники: $|E|=|A|(b-a)^3/(12n^2)$;
- трапеції: $|E|=|A|(b-a)^3/(6n^2)$;
- Сімпсон: математична похибка дорівнює нулю для цієї квадратичної функції за парного `n`; фактична `error` може містити похибку `double`.

### О2.4 — режими накопичення спільної суми

Параметр `accumulation_mode` підтримує:

- `shared_unsafe` — спільний `volatile double` без блокування; контрольований тест використовує `CyclicBarrier`, щоб усі workers прочитали початкове значення до першого запису та відтворили втрачені оновлення;
- `shared_locked` — спільна сума, кожне оновлення якої захищено `ReentrantLock`;
- `local` — кожний worker накопичує власну локальну суму, а головний потік об'єднує часткові результати.

`CyclicBarrier` у `shared_unsafe` є лише засобом контрольованого відтворення гонки в лабораторному експерименті, а не механізмом захисту. Без нього втрати проявлялися б рідше й менш передбачувано. Режим `shared_unsafe` не призначений для штатного використання.

Дослід: `a=0`, `b=14`, `n=10 000 000`, `workers=4`, `method=midpoint`, `order=forward`. Для кожного режиму виконано 6 HTTP-запусків; перший запуск відкинуто як прогрів, у таблиці — медіани запусків 2–6. Сирі дані збережено в `results/dpc-lab2/o2-4-runs.csv`.

| Режим | `value` | Медіана `error` | Медіана `wall_s`, с |
|---|---|---:|---:|
| `shared_unsafe` | змінюється (122.06 – 187.01) | 321.1999475865452 | 0.166893975 |
| `shared_locked` | 457.3333333333821 (медіана) | 4.87148099637125e-11 | 0.307580691 |
| `local` | 457.3333333333165 (усі 5 запусків однакові) | 1.688249540166e-11 | 0.013432645 |

`reference` становив `457.33333333333337`. П'ять вимірювальних запусків `shared_unsafe` дали п'ять різних некоректних значень (від 122.06 до 187.01), що доводить втрату оновлень. Теоретична похибка методу середніх прямокутників при `n = 10 000 000` дорівнює $(b-a)^3/(12n^2)\approx 2.29\cdot10^{-12}$; фактичні похибки захищених режимів (`1.69e-11` для `local`, `4.87e-11` для `shared_locked`) визначаються переважно округленням `double` під час додавання 10⁷ доданків. Їхня відносна похибка — близько 3.7·10⁻¹⁴ і 1.1·10⁻¹³, тобто набагато менша за допуск 1·10⁻⁶.

`shared_locked` у 22.9 раза повільніший за `local` (0.307580691 с проти 0.013432645 с за медіаною), оскільки кожне додавання бере блокування. Час `shared_unsafe` для порівняння продуктивності не використовується, бо результат цього режиму некоректний. Докладніше — у [`../results/dpc-lab2/o2-4-accumulation-modes.md`](../results/dpc-lab2/o2-4-accumulation-modes.md).

### О2.3 — прискорення та профілювання

Апаратне середовище вимірювання: Intel Core i5-14500, 14 фізичних ядер, 20 логічних процесорів; `Runtime.getRuntime().availableProcessors()` повернув 20. Вимірювання виконувалися на `midpoint`, `accumulation_mode=local`, `n = 500 000 000` (значення зафіксовано в стовпці `n` сирих CSV); для кожного числа workers виконано 7 вимірювань. Перед основними вимірюваннями запускався прогрів JVM.

Перший набір вимірювань для 1, 2 і 4 workers:

| Workers | Вимірювань | Медіана, с | Мінімум, с | Максимум, с | Розкид, с |   $S_p$ |    $E_p$ |
|---:|---:|---:|---:|---:|---:|--------:|---------:|
| 1 | 7 | 1.661535 | 1.647620 | 1.685847 | 0.038228 |  1.0000 |   1.0000 |
| 2 | 7 | 0.850848 | 0.835591 | 0.863327 | 0.027736 |  1.9528 |   0.9764 |
| 4 | 7 | 0.452781 | 0.443632 | 0.471695 | 0.028063 |  3.6696 |   0.9174 |

Розширений набір, до якого додано 8 workers (повторне вимірювання без JFR):

| Workers | Вимірювань | Медіана, с | Мінімум, с | Максимум, с | Розкид, с |   $S_p$ |    $E_p$ |
|---:|---:|---:|---:|---:|---:|--------:|---------:|
| 1 | 7 | 1.671811 | 1.652405 | 1.721314 | 0.068909 |  1.0000 |   1.0000 |
| 2 | 7 | 0.852165 | 0.839696 | 0.863231 | 0.023535 |  1.9618 |   0.9809 |
| 4 | 7 | 0.451176 | 0.440808 | 0.495039 | 0.054231 |  3.7054 |   0.9264 |
| 8 | 7 | 0.268817 | 0.257702 | 0.272690 | 0.014988 |  6.2191 |   0.7774 |

Медіана для одного worker становила 1.671811 с, тобто вимога «не менше 1 с» виконана із запасом; мінімальний окремий запуск — 1.652405 с. Обидва набори виконано з однаковим `n`, тож задача й точність не змінювалися; різниця лише в доданому значенні `workers=8`. Медіани для 1, 2 і 4 workers у двох наборах відрізняються менш ніж на 1% (наприклад, 0.852165 і 0.850848 с для 2 workers; 0.451176 і 0.452781 с для 4), що свідчить про відтворюваність вимірювань.

Прискорення та ефективність обчислювалися за формулами:

$$
S_p=T_1/T_p,\qquad E_p=S_p/p.
$$

Профілювання JFR: у Flame Graph / Stack Trace метод `IntegrationTask.contributionAt(int)` мав 262 вибірки, або 67.5% показаних профільних вибірок у відповідному поданні. Це вказує, що основна частина sampled call stack під час обчислення проходила через обчислення внеску інтеграла; 67.5% не слід трактувати як точний відсоток загального CPU time. У зведенні JFR запис тривав 140 с; зареєстровано 393 події `jdk.ExecutionSample`, 79 `jdk.ThreadCPULoad`, 401 `jdk.ThreadPark` та 8 подій `jdk.GarbageCollection`.

Гіпотеза про обмеження прискорення: профіль показує, що час майже повністю припадає на CPU-bound обчислення `contributionAt`, а в режимі `local` немає спільного стану, блокувань і передавання даних. Тому для малих p обмеження створюють лише короткі послідовні частини (створення пулу, об'єднання сум, обчислення еталона), і ефективність близька до 1. Процесор i5-14500 гібридний: 6 продуктивних ядер із hyper-threading і 8 енергоефективних. Припускаємо, що за 8 workers частина потоків потрапляє на повільніші обчислювальні ресурси, тому прискорення ще зростає, а ефективність помітно падає. Змінюваний параметр — `workers` (4 → 8); задача й точність незмінні.

Повторний експеримент без JFR підтвердив гіпотезу частково: медіана зменшилася з 0.451176 с для 4 workers до 0.268817 с для 8 workers, тобто у 1.678 раза швидше, або на 40.4% менше часу. Прискорення відносно одного worker зросло до 6.2191, але ефективність для 8 workers становила 0.7774 (77.74%) проти 0.9264 (92.64%) для 4. Отже, час продовжує зменшуватися, а ефективність падає. Це узгоджується з припущенням про гібридну архітектуру, але не доводить його: окремі вимірювання розподілу потоків по ядрах (наприклад, у диспетчері завдань) не виконувалися. Інші можливі внески — зниження частоти за навантаження на багато ядер і зростання частки послідовної частини.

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

#### 3. Запуск DPC у Docker (основний спосіб)

Docker — основний спосіб запуску платформи й перевірок (так її запускає засіб перевірки); локальний запуск з IntelliJ IDEA потрібен лише для JFR. Для запуску всього DPC-сервісу в контейнері виконайте з кореня репозиторію:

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
- однакові межі `a`, `b`, однакове `n` та `order=forward` (синонім `sequential`; якщо `order` не передано, діє `forward`);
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

Мінімальне тіло `{a, b, n, workers}` також приймається (див. запит 1a у `lab2.http`): `method` тоді `midpoint`, `order` — `forward`, `accumulation_mode` — `local`. Відповідь має вигляд `{id, state, result}`; `value`, `reference`, `error` і `wall_s` лежать у `result`.

Для О2.4 виконайте три запити з однаковими `a`, `b`, `n`, `workers`, `method` та `order`, змінюючи лише `accumulation_mode`:

- `shared_unsafe` — контрольована демонстрація втрати оновлень;
- `shared_locked` — спільна сума з `ReentrantLock`;
- `local` — локальні суми з об'єднанням наприкінці.

Очікується, що `shared_locked` і `local` відповідають еталону в межах похибки чисельного методу та округлення, а `shared_unsafe` у контрольованому сценарії демонструє помітне відхилення. `shared_unsafe` є лише навчальним режимом і не призначений для робочого використання.

Для повторних вимірювань О2.4 (`n = 10 000 000`, 6 запусків на режим, перший — прогрів) використовується скрипт з розділу «Як запустити та повторити перевірку» у [`o2-4-accumulation-modes.md`](../results/dpc-lab2/o2-4-accumulation-modes.md); результати зберігаються в `results/dpc-lab2/o2-4-runs.csv`.

#### 5. Відтворення benchmark О2.3

Benchmark запускається PowerShell-скриптом `tools/benchmark-lab2.ps1`. Він звертається до вже запущеного DPC API, прогріває JVM, надсилає запити з режимом `accumulation_mode=local`, перевіряє точність кожної відповіді та зберігає сирі вимірювання і зведену статистику.

Розширений варіант скрипту налаштовано на `workers=1,2,4,8`. Запуск із параметрами розширеного експерименту:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\benchmark-lab2.ps1 -N 500000000 -Repetitions 7 -WarmupRuns 3
```

Параметри:

| Параметр |    Значення | Призначення |
|---|------------:|---|
| `-N` | `500000000` | Кількість частин інтегрування |
| `-Repetitions` |         `7` | Кількість вимірювань для кожного числа workers |
| `-WarmupRuns` |         `3` | Кількість прогрівальних раундів JVM |
| `-Method` |  `midpoint` | Чисельний метод за замовчуванням |

Перший набір вимірювань для 1, 2 і 4 workers був збережений до розширення скрипту у `benchmark-raw.csv` та `benchmark-summary.csv`. Для повторного експерименту з 1, 2, 4 і 8 workers скрипт використовував імена `benchmark-extended-raw.csv` та `benchmark-extended-summary.csv`. Обидва набори виконано з n = 500 000 000.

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

Параметр `n` задає обсяг роботи. Для початкового і розширеного наборів він має бути незмінним між порівнюваними `workers`. Файл `checks.yaml` містить `dpc.compute.bench_n`, який має відповідати `n`, погодженому для перевірки викладачем; це налаштування checker, а не команда запуску локального benchmark. Поточне значення bench_n — 500 000 000.

У `results/dpc-lab2/` зберігаються звітні Markdown-файли, сирі й зведені CSV та запис JFR, а також `o2-4-runs.csv` з повторними запусками режимів накопичення. Після запуску скриптів переконайтеся, що CSV і `.jfr` збережені, перш ніж переносити результати в інший клон репозиторію.

Усі три пункти О2.1, О2.3 та О2.4 є ядром ЛР2, тому їх не додають до `dpc.items` у `checks.yaml`. Секція `dpc.compute` задає параметри, потрібні викладацькому checker: допуск, контрольне `n` і параметр/значення режимів накопичення.

#### 8. Самоперевірка перед здачею (`tools/check_lab2.py`)

Скрипт `tools/check_lab2.py` — допоміжний засіб (не вимога курсу). Він імітує звернення засобу перевірки викладача до запущеного DPC-сервісу (Python 3, лише стандартна бібліотека):

```powershell
docker compose up -d --build postgres dpc
python tools/check_lab2.py
```

Що робить скрипт:

- **О2.1.** Надсилає `POST /v1/compute` з мінімальним тілом `{a, b, n, workers}` для 1, 2 і 4 workers, шукає `value`, `reference`, `error`, `wall_s`, `workers` в об'єкті `result` і порівнює `value` з еталоном за відносною похибкою (допуск `1e-6`, як у `checks.yaml`).
- **О2.4.** Викликає режими `shared_unsafe`, `shared_locked`, `local` через параметр `accumulation_mode`: для `shared_unsafe` очікується помітна втрата оновлень, для двох інших — збіг з еталоном.
- **О2.3.** Для `--bench-n` (типово 500 000 000, як `bench_n` у `checks.yaml`) виконує по 3 запуски для 1, 2 і 4 workers, друкує медіану, розкид, $S_p$ та $E_p$ і перевіряє, що $T_1 \ge 1$ с.

Підсумок — `усе гаразд`, якщо всі перевірки `[OK]`. Скрипт не замінює `tools/benchmark-lab2.ps1`, CSV і протоколи в `results/dpc-lab2/`: вони є артефактами виконання О2.3 та О2.4.

## Результати та звіти

Підсумкові протоколи розміщено в [`../results/dpc-lab1/`](../results/dpc-lab1/) та [`../results/dpc-lab2/`](../results/dpc-lab2/).

## Межі реалізованого захисту

`ReentrantLock` захищає конкурентні потоки одного екземпляра DPC. Він не є розподіленим блокуванням між кількома контейнерами. Якщо DPC буде масштабовано на кілька екземплярів, для спільного ресурсу потрібен міжпроцесний механізм синхронізації на рівні PostgreSQL або інший розподілений механізм.
