# DPC ЛР2 — результати перевірок

**Тема:** C11 «Поштомати»  
**Компонент:** DPC API, Java 21 / Spring Boot  
**Чисельна модель:** $\lambda(t)=t(14-t)$, `A=1`, `T=14`  
**Дата фіксації результатів:** 18.12.2026

У цій папці зібрані протоколи трьох виконаних основних пунктів ЛР2.

| Пункт | Протокол | Підсумок |
|---|---|---|
| О2.1 | [o2-1-parallel-integration.md](o2-1-parallel-integration.md) | Реалізовано три методи інтегрування та перевірено результати для 1, 2 і 4 workers |
| О2.3 | [o2-3-speedup.md](o2-3-speedup.md) | Виконано benchmark, профілювання JFR і повторний експеримент з 8 workers |
| О2.4 | [o2-4-accumulation-modes.md](o2-4-accumulation-modes.md) | Відтворено втрату оновлень у незахищеному режимі; locked і local відповідають еталону |

## Пункт → де реалізовано → як перевірити

| Пункт | Де реалізовано | Як перевірити |
|---|---|---|
| О2.1 | `ComputeController`, `ParallelIntegrationService`, `IntegrationTask` | `lab2.http`, запити 1a–6; `python tools/check_lab2.py` |
| О2.3 | `tools/benchmark-lab2.ps1`, `baseline-4.jfr`, `o2-3-speedup.md` | `powershell -File tools\benchmark-lab2.ps1 -N 500000000 -Repetitions 7 -WarmupRuns 3` |
| О2.4 | `AccumulationMode`, `SharedAccumulator`, `IntegrationTask.calculateUnsafe` | `lab2.http`, запити 8–10; скрипт з п. 3 |

## Артефакти експериментів

У цій папці зберігаються такі файли результатів:

- `benchmark-raw.csv` та `benchmark-summary.csv` — CSV першого набору вимірювань;
- `benchmark-extended-raw.csv` та `benchmark-extended-summary.csv` — CSV розширеного набору вимірювань;
- `baseline-4.jfr` — запис JFR для аналізу базового паралельного розрахунку;
- `jfr-summary.txt` — текстове зведення результатів профілювання JFR;
- `o2-4-runs.csv` — повторні запуски режимів накопичення (`shared_unsafe`, `shared_locked`, `local`).

Усі три пункти О2.1, О2.3 та О2.4 позначені в методичці як ядро. Тому їх не потрібно додавати до `dpc.items` у кореневому `checks.yaml`; у `checks.yaml` налаштовано лише параметри розрахунку ЛР2.

## Межі

Паралелізм у розрахунку забезпечують потоки однієї JVM, а не окремі процеси. `ReentrantLock` діє лише в межах одного екземпляра сервісу. Усі вимірювання виконано на одній машині.

## Як відтворити запуски

Детальна інструкція з запуску DPC, HTTP-перевірок, benchmark та JFR міститься в [`dpc/README.md`, розділ «Запуск і відтворення перевірок ЛР2`](../../dpc/README.md#запуск-і-відтворення-перевірок-лр2).

Короткий порядок:

```powershell
docker compose up -d --build postgres dpc
```
Локальний запуск через IntelliJ IDEA використовується лише для профілювання JFR. Для benchmark застосовується:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\benchmark-lab2.ps1 -N 500000000 -Repetitions 7 -WarmupRuns 3
```

Примітка щодо `tools/check_lab2.py`: це самоперевірка перед здачею; вона імітує звернення засобу викладача; пояснення скрипта див. у `dpc/README.md`.