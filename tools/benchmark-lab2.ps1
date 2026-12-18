param(
    [string]$BaseUrl = "http://localhost:8000",
    [string]$Token = "dev-token",
    [int]$N = 300000000,
    [int]$Repetitions = 7,
    [int]$WarmupRuns = 3,
    [string]$Method = "midpoint"
)

$ErrorActionPreference = "Stop"

if ($N -lt 1 -or $N -gt 500000000) {
    throw "N must be between 1 and 500000000"
}

if ($Repetitions -lt 3) {
    throw "At least 3 measurements are required"
}

if ($WarmupRuns -lt 1) {
    throw "At least 1 warm-up run is required"
}

# Корінь репозиторію
$repoRoot = (Resolve-Path (
    Join-Path $PSScriptRoot ".."
)).Path

$outputDirectory = Join-Path `
    $repoRoot "results\dpc-lab2"

New-Item -ItemType Directory `
    -Force `
    -Path $outputDirectory | Out-Null

$rawPath = Join-Path `
    $outputDirectory "benchmark-extended-raw.csv"

$summaryPath = Join-Path `
    $outputDirectory "benchmark-extended-summary.csv"

$headers = @{
    Authorization = "Bearer $Token"
}

$results = [System.Collections.Generic.List[object]]::new()
$workerCounts = @(1, 2, 4, 8)
# Функція виконання одного HTTP-запиту
function Invoke-ComputeBenchmark {

    param(
        [int]$Workers,
        [int]$Iteration
    )

    $payload = @{
        a = 0.0
        b = 14.0
        n = $N
        workers = $Workers
        method = $Method
        order = "sequential"
        accumulation_mode = "local"
    }

    $body = $payload | ConvertTo-Json -Compress

    $response = Invoke-RestMethod `
        -Uri "$BaseUrl/v1/compute" `
        -Method Post `
        -Headers $headers `
        -ContentType "application/json" `
        -Body $body `
        -TimeoutSec 600

    # Відповідь має вигляд {id, state, result: {...}}:
    # потрібні поля лежать у result.
    $job = $response.result

    # Перевірка точності
    $expectedReference = 1372.0 / 3.0

    $theoreticalError = 14.0 * 14.0 * 14.0 `
        / (12.0 * $N * $N)

    if ([math]::Abs(
        [double]$job.reference - $expectedReference
    ) -gt 1e-9) {
        throw "Incorrect reference value"
    }

    if ([double]$job.error -gt (
        $theoreticalError + 1e-9
    )) {
        throw "Accuracy check failed for workers=$Workers"
    }

    return [PSCustomObject]@{
        workers = $Workers
        iteration = $Iteration
        wall_s = [double]$job.wall_s
        value = [double]$job.value
        reference = [double]$job.reference
        error = [double]$job.error
        n = $N
        method = $Method
        accumulation_mode = "local"
        timestamp_utc = [DateTime]::UtcNow.ToString("o")
    }
}

# Етап 1. Прогрів JVM
Write-Host ""
Write-Host "=== JVM WARM-UP ===" -ForegroundColor Cyan

for ($i = 1; $i -le $WarmupRuns; $i++) {

    foreach ($workers in $workerCounts) {

        Write-Host "Warm-up: workers=$workers, run=$i"

        $null = Invoke-ComputeBenchmark `
            -Workers $workers `
            -Iteration $i
    }
}

# Етап 2. Основні вимірювання
Write-Host ""
Write-Host "=== BENCHMARK ===" -ForegroundColor Cyan

for ($run = 1; $run -le $Repetitions; $run++) {

    # Чергуємо порядок, щоб зменшити вплив нагрівання CPU.
    if ($run % 2 -eq 1) {
        $workerOrder = @(1, 2, 4, 8)
    }
    else {
        $workerOrder = @(8, 4, 2, 1)
    }

    foreach ($workers in $workerOrder) {

        Write-Host "Measuring: workers=$workers, run=$run"

        $result = Invoke-ComputeBenchmark `
            -Workers $workers `
            -Iteration $run

        $results.Add($result)

        Write-Host (
            "Time: {0:N6} s, error: {1:E3}" -f `
            $result.wall_s, $result.error
        )
    }
}

# Збереження сирих результатів
$results | Export-Csv `
    -Path $rawPath `
    -NoTypeInformation `
    -Encoding UTF8

# Етап 3. Статистична обробка
$basicSummary = foreach ($workers in $workerCounts) {

    $times = @(
        $results |
        Where-Object { $_.workers -eq $workers } |
        ForEach-Object { [double]$_.wall_s } |
        Sort-Object
    )

    $count = $times.Count

    if ($count % 2 -eq 1) {
        $median = $times[[int][math]::Floor($count / 2)]
    }
    else {
        $middle = [int]($count / 2)

        $median = (
            $times[$middle - 1] + $times[$middle]
        ) / 2.0
    }

    $spread = $times[-1] - $times[0]

    [PSCustomObject]@{
        workers = $workers
        measurements = $count
        median_s = $median
        min_s = $times[0]
        max_s = $times[-1]
        spread_s = $spread
    }
}

$t1 = [double](
    $basicSummary |
    Where-Object { $_.workers -eq 1 }
).median_s

$summary = foreach ($item in $basicSummary) {

    $speedup = $t1 / $item.median_s

    $efficiency = $speedup / $item.workers

    [PSCustomObject]@{
        workers = $item.workers
        measurements = $item.measurements
        median_s = [math]::Round($item.median_s, 6)
        min_s = [math]::Round($item.min_s, 6)
        max_s = [math]::Round($item.max_s, 6)
        spread_s = [math]::Round($item.spread_s, 6)
        speedup = [math]::Round($speedup, 4)
        efficiency = [math]::Round($efficiency, 4)
    }
}

$summary | Export-Csv `
    -Path $summaryPath `
    -NoTypeInformation `
    -Encoding UTF8

# Виведення таблиці
Write-Host ""
Write-Host "=== FINAL RESULTS ===" -ForegroundColor Green

$summary | Format-Table -AutoSize | Out-Host

Write-Host "Raw results: $rawPath"
Write-Host "Summary: $summaryPath"

if ($t1 -lt 1.0) {
    Write-Warning (
        "Single-worker runtime is below 1 second. " +
        "Increase N and repeat the benchmark."
    )
}
else {
    Write-Host "Single-worker runtime satisfies the 1-second requirement."
}