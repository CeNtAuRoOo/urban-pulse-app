#requires -Version 7.0
[CmdletBinding()]
param(
    [ValidateSet('backend', 'audit', 'context', 'all', 'tools', 'independent', 'e2e')]
    [string]$Target = 'all',
    [switch]$Unit,
    [switch]$Integration,
    [switch]$Docker,
    [switch]$Seed,
    [string]$Python,
    [string]$EnvFile = 'scripts/env/audit.independent.env'
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/lib/common.ps1"

if ($Unit -and $Integration) { throw 'Elige -Unit o -Integration.' }
if (($Unit -or $Integration -or $Docker) -and $Target -notin 'backend', 'audit', 'context', 'all') {
    throw '-Unit, -Integration y -Docker se aplican a backend, audit, context y all.'
}
if ($Seed -and $Target -ne 'e2e') { throw '-Seed requiere -Target e2e.' }
if ($Target -in 'independent', 'tools') {
    if (-not $Python) {
        $bin = if ($IsWindows) { 'Scripts/python.exe' } else { 'bin/python' }
        $venv = Join-Path $PSScriptRoot "../tools/rabbitmq/.venv/$bin"
        $Python = if (Test-Path -LiteralPath $venv) { $venv } elseif ($IsWindows) { 'python' } else { 'python3' }
    }
    $Python = (Get-Command -Name $Python -CommandType Application | Select-Object -First 1).Source
}
if ($PSBoundParameters.ContainsKey('EnvFile')) {
    if ($Target -ne 'independent') { throw '-EnvFile requiere -Target independent.' }
    $EnvFile = (Resolve-Path -LiteralPath $EnvFile).Path
}

function Invoke-Maven {
    param([string]$Pom)
    if (-not $Docker) {
        Invoke-Tool mvn -B -ntp -f $Pom @args
        return
    }

    $module = Split-Path $Pom
    $options = @('run', '--rm', '-w', "/project/$module",
                 '-v', "${PWD}/$module/pom.xml:/project/$module/pom.xml:ro",
                 '-v', "${PWD}/$module/src:/project/$module/src:ro",
                 '-v', "${PWD}/$module/target:/output",
                 '-v', 'urban-pulse-test-maven:/root/.m2')
    if ($module -eq 'backend') {
        $options += '-v', "${PWD}/backend/dev/database:/project/backend/dev/database:ro",
                    '-v', "${PWD}/k6/fixtures:/project/k6/fixtures:ro"
    } else {
        $options += '-v', "${PWD}/docs/events/examples:/project/docs/events/examples:ro"
    }
    if ($args -contains 'verify') {
        # Testcontainers crea las bases y RabbitMQ en el Docker del equipo.
        $options += '-v', '/var/run/docker.sock:/var/run/docker.sock'
        if ($IsWindows -or $IsMacOS) {
            $options += '-e', 'TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal'
        }
    }
    # Las clases se quedan en Linux. El IDE del host solo comparte los informes.
    $run = @'
mvn -B -ntp "$@" || result=$?
for dir in surefire-reports failsafe-reports; do
    if [ -d "target/$dir" ]; then
        cp -R "target/$dir" /output/
    fi
done
exit "${result:-0}"
'@
    Invoke-Tool docker @options maven:3.9.16-eclipse-temurin-25 sh -ec ($run.Replace("`r", '')) sh @args
}

Invoke-UrbanPulse {
    switch ($Target) {
        'tools' {
            $files = Get-ChildItem audit-service/dev, tools/integration, tools/contracts -Recurse -Filter '*.mjs' -File
            foreach ($file in $files) { Invoke-Tool node --check $file.FullName }
            $tests = @($files | Where-Object Name -Like '*.test.mjs' | ForEach-Object FullName)
            Invoke-Tool node --test @tests
            Invoke-Tool $Python -B -m unittest discover -s tools/rabbitmq
        }
        'independent' {
            Invoke-Tool node tools/integration/independent.mjs $EnvFile $Python
        }
        'e2e' {
            $options = @()
            if ($Seed) { $options += '--seed' }
            Invoke-Tool node tools/integration/integration-e2e.mjs @options
        }
        default {
            $modules = if ($Target -eq 'all') { 'backend', 'audit', 'context' } else { $Target }
            foreach ($module in $modules) {
                if ($module -eq 'context') {
                    $scope = if ($Unit) { 'unit' } elseif ($Integration) { 'integration' } else { 'all' }
                    Invoke-Tool node tools/integration/context.mjs $scope
                    continue
                }
                $pom, $profile = if ($module -eq 'backend') {
                    'backend/pom.xml', 'postgres-it'
                } else {
                    'audit-service/pom.xml', 'integration'
                }
                if ($Unit) {
                    Invoke-Maven $pom clean test
                } else {
                    $goals = @('clean', 'verify', "-P$profile")
                    if (-not $Integration) {
                        $goals += 'javadoc:javadoc', '-Ddoclint=all'
                    }
                    Invoke-Maven $pom @goals
                }
            }
        }
    }
}
