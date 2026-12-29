#requires -Version 7.0

[CmdletBinding()]
param(
    [ValidateSet('all', 'c4', 'relational', 'classes', 'audit', 'context', 'system')]
    [string]$Group = 'all'
)

$ErrorActionPreference = 'Stop'
$mermaid = Get-Command -Name mmdc -CommandType Application -ErrorAction SilentlyContinue |
    Select-Object -First 1
if (-not $mermaid) {
    throw 'Se necesita Mermaid CLI (mmdc) en el PATH para generar los SVG.'
}

$directory = Join-Path $PSScriptRoot '../docs/diagrams'
$pattern = @{
    all = '*.mmd'
    c4 = 'c4-*.mmd'
    relational = 'relacional-*.mmd'
    classes = 'clases-*.mmd'
    audit = 'auditoria-*.mmd'
    context = 'contexto-*.mmd'
    system = 'sistema-*.mmd'
}[$Group]
$sources = @(Get-ChildItem -LiteralPath $directory -File -Filter $pattern | Sort-Object Name)
if ($sources.Count -eq 0) {
    throw "No hay fuentes Mermaid en $directory para el grupo $Group."
}

$images = Join-Path $directory 'images'
[void][System.IO.Directory]::CreateDirectory($images)

foreach ($source in $sources) {
    $target = Join-Path $images ($source.BaseName + '.svg')
    & $mermaid.Source -i $source.FullName -o $target
    if ($LASTEXITCODE -ne 0) {
        throw "No se pudo generar $($source.Name) con Mermaid CLI (código $LASTEXITCODE)."
    }
    Write-Output $target
}
