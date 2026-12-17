# DPC ЛР4. Пакетний звіт у Spark

Тема C11 «Поштомати».

## О4.2. Пакетний звіт через API

Реалізовано звіт завантаження поштоматів за розмірами посилок і днями. Для розрахунку використовується Apache Spark та Java 21.

Тестові дані знаходяться в папці `fixtures`:
- `history.csv` — історія посилок;
- `lockers.csv` — довідник поштоматів.

Контрольний набір містить 8 посилок і 2 поштомати.

Перед обчисленням дані перетворюються у формат Parquet. У Spark виконується з'єднання з довідником та групування за поштоматом, днем і розміром посилки.

День визначається за датою закладання посилки в UTC.

У звіті:
- `parcel_count` — кількість закладених посилок;
- `picked_count` — кількість посилок із цієї групи, які згодом забрали.

Результат зберігається у форматах Parquet і JSON.

## О4.3. Незалежний еталон

Для перевірки результатів реалізовано окремий розрахунок на Java без використання Spark.

Результати порівнюються за ключами групування, незалежно від порядку рядків.

## Маршрути API

| Метод | Маршрут | Призначення |
|---|---|---|
| POST | `/v1/reports/main/refresh` | Запуск звіту |
| GET | `/v1/reports/main` | Стан і результат звіту |
| GET | `/v1/reports/main/reference` | Незалежний еталон |

Маршрути описано в `dpc/openapi.yaml`.

## Запуск

Команда з кореня репозиторію:

```bash
docker compose -f compose.yaml -f dpc/compose.spark.yaml -f dpc/compose.spark-api.yaml up -d --build spark-worker-1 spark-worker-2 dpc
```

Запускаються DPC-сервер, PostgreSQL, Spark Master і два Spark Workers.

Запуск звіту:

```bash
curl -X POST -H "Authorization: Bearer dev-token" http://localhost:8000/v1/reports/main/refresh
```

Отримання результату:

```bash
curl -H "Authorization: Bearer dev-token" http://localhost:8000/v1/reports/main
```

Отримання еталона:

```bash
curl -H "Authorization: Bearer dev-token" http://localhost:8000/v1/reports/main/reference
```

## Результати перевірки

| Показник | Spark | Еталон |
|---|---:|---:|
| Кількість груп | 7 | 7 |
| Закладено посилок | 8 | 8 |
| Забрано посилок | 6 | 6 |

Результати всіх груп збіглися.

Перевірено запуск Spark-кластера, запуск звіту через API, отримання результату та порівняння з еталоном.

GitHub Actions:
- [Тести Java та Spark](https://github.com/elllenoshka/parcel_locker_system/actions/runs/49002779563)
- [Перевірка Spark-кластера](https://github.com/elllenoshka/parcel_locker_system/actions/runs/49002779417)
- [Комплексна перевірка API](https://github.com/elllenoshka/parcel_locker_system/actions/runs/49002779420)

Пункти ядра О4.2 та О4.3 виконано і перевірено. Пункти О4.1, О4.4 та О4.5 поки не виконувалися.
