$projectRoot = Join-Path $PSScriptRoot '../..'

function Invoke-UrbanPulse {
    param([scriptblock]$Task)
    Push-Location -LiteralPath $projectRoot
    try { & $Task } finally { Pop-Location }
}

# PowerShell 7 no siempre propaga los errores de programas externos.
function Invoke-Tool {
    param([string]$Executable)
    # En Windows, npm.ps1 vuelve a interpretar la línea y pierde los argumentos reenviados.
    $command = Get-Command -Name $Executable -CommandType Application | Select-Object -First 1
    & $command.Source @args
    if ($LASTEXITCODE -ne 0) {
        throw "$Executable terminó con código $LASTEXITCODE."
    }
}
