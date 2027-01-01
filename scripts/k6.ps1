#requires -Version 7.0
[CmdletBinding(DefaultParameterSetName = 'Suite')]
param(
    [Parameter(ParameterSetName = 'Suite')]
    [ValidateSet('offline', 'binary', 'smoke', 'acceptance', 'dashboard', 'load', 'stress', 'spike', 'soak', 'explore')]
    [string]$Suite = 'acceptance',

    [Parameter(Mandatory, ParameterSetName = 'Scenario')]
    [ValidateNotNullOrEmpty()]
    [string[]]$Scenario,
    [switch]$Observability
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/lib/common.ps1"

$partial = $PSCmdlet.ParameterSetName -eq 'Scenario'
if ($Observability -and !$partial -and $Suite -in 'offline', 'binary') {
    throw '-Observability requiere un ensayo en el laboratorio.'
}
$options = @()
if ($Observability) { $options += '--observability' }

Invoke-UrbanPulse {
    if ($partial) {
        Invoke-Tool node k6/run.mjs partial ($Scenario -join ',') @options
    } elseif ($Suite -eq 'offline') {
        $files = Get-ChildItem k6/lib, k6/scenarios, k6/tests, k6 -File |
            Where-Object { $_.Extension -in '.js', '.mjs' }
        foreach ($file in $files) { Invoke-Tool node --check $file.FullName }
        Invoke-Tool node --experimental-vm-modules --test k6/tests/offline.test.mjs k6/tests/measure.test.mjs k6/tests/plan.test.mjs
    } elseif ($Suite -eq 'binary') {
        # Una etiqueta por ejecución, sin sustituir la imagen de otra sesión.
        $tag = 'urbanpulse-k6-test:' + [Guid]::NewGuid().ToString('N')
        if (Invoke-Tool docker image ls -q $tag) { throw 'Ya existe la etiqueta reservada.' }
        Invoke-Tool docker build -t $tag k6/tests
        $id = Invoke-Tool docker image inspect -f '{{.Id}}' $tag
        try {
            Invoke-Tool docker run --rm --network none -v "${PWD}/k6:/app/k6:ro" `
                -v "${PWD}/tools/integration:/app/tools/integration:ro" $id
        } finally {
            if ((Invoke-Tool docker image inspect -f '{{.Id}}' $tag) -ne $id) { throw 'Imagen reemplazada.' }
            Invoke-Tool docker image rm $tag
        }
    } else {
        Invoke-Tool node k6/run.mjs $Suite.ToLowerInvariant() @options
    }
}
