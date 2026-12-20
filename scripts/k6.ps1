#requires -Version 7.0
[CmdletBinding(DefaultParameterSetName = 'Suite')]
param(
    [Parameter(ParameterSetName = 'Suite')]
    [ValidateSet('offline', 'binary', 'smoke', 'acceptance', 'load', 'stress', 'spike', 'soak', 'explore')]
    [string]$Suite = 'acceptance',

    [Parameter(Mandatory, ParameterSetName = 'Scenario')]
    [ValidateNotNullOrEmpty()]
    [string[]]$Scenario
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/lib/common.ps1"

$partial = $PSCmdlet.ParameterSetName -eq 'Scenario'
Invoke-UrbanPulse {
    if ($partial) {
        Invoke-Tool node k6/run.mjs partial ($Scenario -join ',')
    } elseif ($Suite -eq 'offline') {
        $files = Get-ChildItem k6/lib, k6/scenarios, k6/tests, k6 -File |
            Where-Object { $_.Extension -in '.js', '.mjs' }
        foreach ($file in $files) { Invoke-Tool node --check $file.FullName }
        Invoke-Tool node --experimental-vm-modules --test k6/tests/offline.test.mjs k6/tests/measure.test.mjs k6/tests/plan.test.mjs
    } elseif ($Suite -eq 'binary') {
        Invoke-Tool docker build -t urbanpulse-k6-test:ci k6/tests
        Invoke-Tool docker run --rm --network none -v "${PWD}/k6:/app/k6:ro" `
            -v "${PWD}/tools/integration:/app/tools/integration:ro" urbanpulse-k6-test:ci
    } else {
        Invoke-Tool node k6/run.mjs $Suite.ToLowerInvariant()
    }
}
