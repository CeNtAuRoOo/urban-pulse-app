#requires -Version 7.0
[CmdletBinding()]
param(
    [ValidateSet('dev', 'backend', 'audit', 'integration')]
    [string]$Mode = 'dev',
    [ValidateSet('up', 'stop', 'status', 'logs', 'config', 'ingest')]
    [string]$Action = 'up',
    [switch]$Build,
    [switch]$Seed,
    [ValidatePattern('^up-context-[a-z0-9]{8,32}$')]
    [string]$IntegrationProject,
    [switch]$Web
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/lib/common.ps1"

if (($Seed -or $Web -or $IntegrationProject) -and $Mode -ne 'integration') {
    throw 'Los parámetros -Seed, -Web y -IntegrationProject son exclusivos de integration.'
}
if ($Mode -eq 'audit' -and $Action -eq 'ingest') { throw 'El modo audit no incluye contexto.' }
if ($Build -and $Action -ne 'up') { throw '-Build requiere la acción up.' }

Invoke-UrbanPulse {
    $profile = $Mode.ToLowerInvariant()
    # Compose da precedencia al proceso sobre --env-file. El laboratorio jamás debe
    # heredar claves, fuentes u orígenes de un entorno real.
    if ($profile -eq 'integration' -and (Get-ChildItem Env: | Where-Object { $_.Name -like 'CONTEXT_*' })) {
        throw 'Usa una sesión sin variables CONTEXT_* exportadas para el entorno sintético.'
    }
    $development = $profile -in 'dev', 'backend'
    $auditFile = switch ($profile) {
        'audit'       { 'scripts/env/audit.independent.env' }
        'integration' { 'scripts/env/audit.integration.env' }
        default       { 'audit-service/.env.development' }
    }
    $backendFile = if ($development) { 'backend/.env.development' } else { 'scripts/env/backend.integration.env' }
    $webFile = if ($development) { 'frontend/.env.development' } else { 'scripts/env/frontend.test.env' }

    $contextFile = if ($development) { 'urban-context-service/.env.development' } else { 'scripts/env/urban-context-service.integration.env' }

    # Validar cada archivo por separado antes de renovar los volúmenes.
    if ($Action -in 'up', 'config', 'ingest') {
        $services = @{ 'audit-service' = $auditFile }
        if ($profile -ne 'audit') { $services.backend = $backendFile; $services['urban-context-service'] = $contextFile }
        if ($profile -eq 'dev' -or $Web) { $services.frontend = $webFile }
        foreach ($service in $services.Keys) {
            $file = $services[$service]
            $entries = Get-Content -LiteralPath $file
            foreach ($line in Get-Content -LiteralPath "$service/.env.example") {
                if ($line -notmatch '^([A-Z0-9_]+)=') { continue }
                $key = $Matches[1]
                $pattern = if ($key -in 'MAIL_USERNAME', 'MAIL_PASSWORD', 'CONTEXT_AEMET_KEY', 'CONTEXT_SOURCES') { "^$key=" } else { "^$key=(?!#####$)\S" }
                if (!($entries -cmatch $pattern)) { throw "Falta $key en $file." }
            }
        }
    }

    # La extracción cambia el checksum de V1. El proyecto anterior conserva sus volúmenes.
    $project = if ($profile -eq 'integration') { 'urban-pulse-integration-context' } else { "urban-pulse-$profile" }
    if ($IntegrationProject) { $project = $IntegrationProject }
    $stack = @('compose', '-f', 'compose.yaml', '-p', $project,
               '--env-file', 'scripts/env/compose.env', '--env-file', $backendFile,
               '--env-file', $auditFile, '--profile', $profile)
    if ($profile -ne 'audit') { $stack += '--env-file', $contextFile }
    if ($profile -eq 'integration') { $stack += '--env-file', $webFile }
    # Incluye los servicios opcionales al consultar o detener la sesión completa.
    $inspect = $Action -in 'stop', 'status', 'logs'
    if ($Mode -eq 'integration') {
        if ($Seed -or $inspect) { $stack += '--profile', 'seed' }
        if ($Web -or $inspect) { $stack += '--profile', 'web' }
    }

    switch ($Action) {
        'ingest' {
            Invoke-Tool docker @stack run --rm --no-deps context-ingest python -m urban_context_service.ingestion once
        }
        'config' { Invoke-Tool docker @stack config --quiet }
        'status' { Invoke-Tool docker @stack ps --all }
        'logs'   { Invoke-Tool docker @stack logs --tail 100 --follow }
        'stop'   { Invoke-Tool docker @stack stop }
        'up' {
            Invoke-Tool docker @stack config --quiet
            if ($Build) { Invoke-Tool docker @stack build }
            if ($development) {
                # Solo los contenedores de este proyecto y sus volúmenes anónimos.
                # Las cachés de dependencias tienen nombre y se conservan.
                Invoke-Tool docker @stack rm -s -f -v
            }
            Invoke-Tool docker @stack up -d
        }
    }
}
