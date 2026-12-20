#requires -Version 7.0
[CmdletBinding()]
param([switch]$Validate)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/lib/common.ps1"

Invoke-UrbanPulse {
    if (-not (Test-Path 'tools/openapi/node_modules/@redocly/cli/bin/cli.js')) {
        Invoke-Tool npm --prefix tools/openapi ci
    }
    if ($Validate) {
        Invoke-Tool npm --prefix tools/openapi run validate
        Invoke-Tool node tools/contracts/sync-http.mjs --check
        Invoke-Tool node --test tools/openapi/contracts.test.mjs tools/openapi/events.test.mjs
    } else {
        Invoke-Tool npm --prefix tools/openapi run generate
    }
}
