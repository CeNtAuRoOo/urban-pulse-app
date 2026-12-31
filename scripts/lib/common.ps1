$projectRoot = Join-Path $PSScriptRoot '../..'

function Invoke-UrbanPulse {
    param([scriptblock]$Task)
    # Docker y las herramientas del proyecto emiten UTF-8. PowerShell en Windows puede
    # decodificar la salida con la página OEM, incluso al pasar JSON por una tubería.
    $encoding = [Console]::OutputEncoding
    $needsUtf8 = $IsWindows -and $encoding.CodePage -ne 65001
    Push-Location -LiteralPath $projectRoot
    try {
        if ($needsUtf8) { [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false) }
        & $Task
    } finally {
        Pop-Location
        if ($needsUtf8) { [Console]::OutputEncoding = $encoding }
    }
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
