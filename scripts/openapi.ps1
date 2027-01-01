#requires -Version 7.0
[CmdletBinding()]
param([switch]$Validate, [switch]$Context, [switch]$Swagger)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/lib/common.ps1"

Invoke-UrbanPulse {
    if ($Context) {
        # Comparte la generación con la aplicación. La CI coteja el JSON versionado también en pytest.
        $path = 'docs/api/urban-context-service/openapi.json'
        $lines = & uv run --directory urban-context-service --locked python -X utf8 -m urban_context_service.main
        if ($LASTEXITCODE -ne 0) { throw 'No se pudo generar el contrato de contexto.' }
        $json = ($lines -join "`n") + "`n"
        if ($Validate) {
            if ($json -cne ([IO.File]::ReadAllText((Resolve-Path $path))).Replace("`r", '')) {
                throw 'El contrato de contexto no coincide con FastAPI.'
            }
        } else {
            [IO.File]::WriteAllText((Join-Path $PWD $path), $json)
        }
    }
    if (!(Test-Path 'tools/openapi/node_modules/@redocly/cli/bin/cli.js') -or
        !(Test-Path 'tools/openapi/node_modules/swagger-ui-dist/swagger-ui-bundle.js')) {
        Invoke-Tool npm --prefix tools/openapi ci
    }
    if ($Validate) {
        Invoke-Tool npm --prefix tools/openapi run validate
        Invoke-Tool node tools/contracts/sync-http.mjs --check
        Invoke-Tool node --test tools/openapi/contracts.test.mjs tools/openapi/events.test.mjs
    } else {
        Invoke-Tool npm --prefix tools/openapi run generate
    }
    if ($Swagger) {
        Invoke-Tool node tools/openapi/swagger.mjs
    }
}
