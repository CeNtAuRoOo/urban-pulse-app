#requires -Version 7.0
[CmdletBinding(DefaultParameterSetName = 'Check')]
param(
    [Parameter(ParameterSetName = 'Check')][switch]$Check,
    [Parameter(ParameterSetName = 'Generate')][switch]$Generate
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/lib/common.ps1"

Invoke-UrbanPulse {
    if (-not (Test-Path 'tools/openapi/node_modules/yaml/package.json')) {
        Invoke-Tool npm --prefix tools/openapi ci
    }
    $options = @()
    if (-not $Generate) { $options += '--check' }
    Invoke-Tool node tools/contracts/generate-event-schema.mjs @options
    Invoke-Tool node tools/contracts/generate-event-schema.mjs --v2 @options
    Invoke-Tool node tools/contracts/sync-producer-contract.mjs @options
}
