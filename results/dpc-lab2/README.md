# DPC ЛР2 — результати перевірок

**Тема:** C11 «Поштомати»  
**Компонент:** DPC API, Java 21 / Spring Boot  
**Чисельна модель:** $\lambda(t)=t(14-t)$, `A=1`, `T=14`  
**Дата фіксації результатів:** 04.12.2026

У цій папці зібрані протоколи трьох виконаних основних пунктів ЛР2.

| Пункт | Протокол | Підсумок |
|---|---|---|
| О2.1 | [o2-1-parallel-integration.md](o2-1-parallel-integration.md) | Реалізовано три методи інтегрування та перевірено результати для 1, 2 і 4 workers |
| О2.3 | [o2-3-speedup.md](o2-3-speedup.md) | Виконано benchmark, профілювання JFR і повторний експеримент з 8 workers |
| О2.4 | [o2-4-accumulation-modes.md](o2-4-accumulation-modes.md) | Відтворено втрату оновлень у незахищеному режимі; locked і local відповідають еталону |

## Артефакти експериментів

Очікувані файли, які зберігаються в цій папці після запуску інструментів:

- `benchmark-raw.csv` — початкові вимірювання для 1, 2 і 4 workers;
- `benchmark-summary.csv` — зведення першого benchmark;
- `benchmark-extended-raw.csv` — розширені вимірювання для 1, 2, 4 і 8 workers;
- `benchmark-extended-summary.csv` — зведення розширеного benchmark;
- `baseline-4.jfr` — запис JFR для аналізу базового паралельного розрахунку.

Сирі CSV та запис JFR не включено до текстових протоколів автоматично: їх потрібно зберігати з фактичних запусків, щоб результати можна було повторно перевірити.

Усі три пункти О2.1, О2.3 та О2.4 позначені в методичці як ядро. Тому їх не потрібно додавати до `dpc.items` у кореневому `checks.yaml`; у `checks.yaml` налаштовано лише параметри розрахунку ЛР2.

## Як відтворити запуски

Детальна інструкція з запуску DPC, HTTP-перевірок, benchmark та JFR міститься в [`dpc/README.md`, розділ «Запуск і відтворення перевірок ЛР2`](../../dpc/README.md#запуск-і-відтворення-перевірок-лр2).

Короткий порядок:

```powershell
mvn -f .\dpc\pom.xml test
docker compose up -d postgres
docker compose stop dpc
```

Після цього для локального експерименту запускається `DpcApplication.java` в IntelliJ IDEA. Для benchmark використовується:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\benchmark-lab2.ps1 -N 300000000 -Repetitions 7 -WarmupRuns 3
```

Профілювання JFR і HTTP-перевірки О2.1/О2.4 описані у відповідних протоколах та в DPC README.
