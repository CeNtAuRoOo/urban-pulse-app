param([string]$EnvFile = 'audit-service/.env.example')
$ErrorActionPreference = 'Stop'
foreach ($line in Get-Content -LiteralPath $EnvFile) {
    if ($line -match '^[A-Z_]+=') {
        $pair = $line -split '=', 2
        [Environment]::SetEnvironmentVariable($pair[0], $pair[1], 'Process')
    }
}
function Compose {
    & docker compose --env-file $EnvFile -f compose.audit.yaml @args
    if ($LASTEXITCODE -ne 0) { throw 'Compose falló' }
}
function CheckHttp([string]$Path, [int]$Expected, [string]$Token = '') {
    $headers = @{}
    if ($Token) { $headers.Authorization = "Bearer $Token" }
    $response = Invoke-WebRequest "http://localhost:8081$Path" -Headers $headers -SkipHttpErrorCheck -TimeoutSec 15
    if ([int]$response.StatusCode -ne $Expected) { throw "HTTP inesperado: $Path = $($response.StatusCode)" }
    Write-Output "PASS HTTP $Expected $Path"
}
CheckHttp '/api/v1/audit-events' 200 'fixture-admin'
CheckHttp '/api/v1/audit-events' 200 'fixture-auditor'
CheckHttp '/api/v1/audit-events' 403 'fixture-citizen'
CheckHttp '/api/v1/audit-events' 401 'fixture-invalid'
CheckHttp '/api/v1/reports/019b0000-0000-7000-8000-000000000030/history' 200 'fixture-citizen'
CheckHttp '/api/v1/reports/019b0000-0000-7000-8000-000000000030/history' 404 'fixture-auditor'
$queues = Compose exec -T rabbitmq rabbitmqctl list_queues -p $env:RABBITMQ_VHOST name messages consumers
foreach ($queue in 'urbanpulse.audit.v1','urbanpulse.audit.v2','urbanpulse.audit.dlq') {
    $row = $queues | Where-Object { ($_ -split '\s+')[0] -eq $queue }
    if (-not $row) { throw "Falta la cola $queue" }
    Write-Output $row
}
foreach ($group in 'liveness','queries','ingestion') { CheckHttp "/actuator/health/$group" 200 }

Compose stop backend-fixture
try {
    Compose restart audit-service
    $ready = $false
    for ($attempt = 0; $attempt -lt 40; $attempt++) {
        try {
            $health = Invoke-WebRequest 'http://localhost:8081/actuator/health/ingestion' -SkipHttpErrorCheck -TimeoutSec 3
            if ([int]$health.StatusCode -eq 200) { $ready = $true; break }
        } catch { }
        Start-Sleep -Seconds 1
    }
    if (!$ready) { throw 'La ingesta no arrancó sin backend' }
    CheckHttp '/actuator/health/liveness' 200
    CheckHttp '/actuator/health/ingestion' 200
    CheckHttp '/actuator/health/queries' 503
    CheckHttp '/api/v1/audit-events' 503 'fixture-admin'
    $event = Get-Content 'audit-service/docs/examples/report-created.json' -Raw | ConvertFrom-Json -AsHashtable
    # UUIDv7 nuevo para evitar falsos positivos entre ejecuciones.
    $timestamp = "{0:x12}" -f ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())
    $random = [guid]::NewGuid().ToString("N")

    $event.id = "$($timestamp.Substring(0,8))-$($timestamp.Substring(8,4))-7$($random.Substring(0,3))-8$($random.Substring(3,3))-$($random.Substring(6,12))"

    $eventId = $event.id
    $event.occurredAt = [DateTime]::UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ")
    $event.summary = 'Ensayo sintético con backend HTTP detenido'
    $fixturePath = 'audit-service/target/outage-event.json'
    New-Item -ItemType Directory -Force 'audit-service/target' | Out-Null
    $event | ConvertTo-Json -Depth 10 | Set-Content -LiteralPath $fixturePath -Encoding utf8
    & audit-service/.venv/Scripts/python audit-service/scripts/publish-fixture.py $fixturePath
    if ($LASTEXITCODE -ne 0) { throw 'Falló publicación sintética' }
    $stored = $false
    for ($attempt = 0; $attempt -lt 15; $attempt++) {
        $count = Compose exec -T audit-postgres psql -U $env:AUDIT_MIGRATOR_USER -d audit -tAc "select count(*) from audit_events where id='$eventId'"
        if (($count | Out-String).Trim() -eq '1') { $stored = $true; break }
        Start-Sleep -Seconds 1
    }
    if (!$stored) { throw 'El evento no se persistió durante la caída del backend' }
    Write-Output 'PASS evento persistido con backend detenido y auditoría recién reiniciada'
} finally { Compose start backend-fixture }
for ($attempt = 0; $attempt -lt 15; $attempt++) {
    $health = Invoke-WebRequest 'http://localhost:8081/actuator/health/queries' -SkipHttpErrorCheck
    if ([int]$health.StatusCode -eq 200) { break }
    Start-Sleep -Seconds 1
}
CheckHttp "/api/v1/audit-events/$eventId" 200 'fixture-admin'
CheckHttp '/actuator/health/queries' 200
Write-Output 'PASS Compose REST, recuperación e ingesta independiente'
