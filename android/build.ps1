param(
    [Parameter(Mandatory)] [string]$AndroidJar,
    [Parameter(Mandatory)] [string]$BuildTools,
    [Parameter(Mandatory)] [string]$JavaHome,
    [Parameter(Mandatory)] [string]$OutputDirectory,
    [Parameter(Mandatory)] [string]$Keystore,
    [string]$KeyAlias = 'gowatch'
)

$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = (Resolve-Path -LiteralPath $JavaHome).Path
$AndroidJar = (Resolve-Path -LiteralPath $AndroidJar).Path
$BuildTools = (Resolve-Path -LiteralPath $BuildTools).Path
$Keystore = (Resolve-Path -LiteralPath $Keystore).Path
if ([string]::IsNullOrWhiteSpace($env:GOWATCH_STORE_PASS)) {
    throw 'Set GOWATCH_STORE_PASS to the keystore password before building.'
}

function Invoke-Checked([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build command failed ($LASTEXITCODE): $Program" }
}

$out = (New-Item -ItemType Directory -Force $OutputDirectory).FullName
$temp = (New-Item -ItemType Directory -Path (Join-Path $out "work-$([guid]::NewGuid())")).FullName
try {
    $classes = (New-Item -ItemType Directory -Path (Join-Path $temp 'classes')).FullName
    $dex = (New-Item -ItemType Directory -Path (Join-Path $temp 'dex')).FullName
    $unsigned = Join-Path $temp 'unsigned.apk'
    $aligned = Join-Path $temp 'aligned.apk'
    $signed = Join-Path $temp 'GO-Watch-Companion-1.0.0.apk'
    $resources = Join-Path $temp 'resources.zip'
    Invoke-Checked (Join-Path $BuildTools 'aapt2.exe') @('compile','--dir',(Join-Path $PSScriptRoot 'res'),'-o',$resources)
    Invoke-Checked (Join-Path $BuildTools 'aapt2.exe') @('link','-o',$unsigned,'-I',$AndroidJar,'--manifest',(Join-Path $PSScriptRoot 'AndroidManifest.xml'),$resources)
    $sources = @(Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.java' -File | Sort-Object Name | ForEach-Object FullName)
    Invoke-Checked (Join-Path $env:JAVA_HOME 'bin/javac.exe') (@('--release','8','-encoding','UTF-8','-classpath',$AndroidJar,'-d',$classes) + $sources)
    $inputs = @(Get-ChildItem -LiteralPath $classes -Recurse -Filter '*.class' -File | Sort-Object FullName | ForEach-Object FullName)
    Invoke-Checked (Join-Path $BuildTools 'd8.bat') (@('--lib',$AndroidJar,'--min-api','31','--output',$dex) + $inputs)
    Invoke-Checked (Join-Path $env:JAVA_HOME 'bin/jar.exe') @('uf',$unsigned,'-C',$dex,'classes.dex')
    Invoke-Checked (Join-Path $BuildTools 'zipalign.exe') @('-f','4',$unsigned,$aligned)
    $sign = @('sign','--ks',$Keystore,'--ks-pass','env:GOWATCH_STORE_PASS','--ks-key-alias',$KeyAlias,
        '--v4-signing-enabled','false','--out',$signed)
    if (![string]::IsNullOrWhiteSpace($env:GOWATCH_KEY_PASS)) { $sign += @('--key-pass','env:GOWATCH_KEY_PASS') }
    Invoke-Checked (Join-Path $BuildTools 'apksigner.bat') ($sign + $aligned)
    Invoke-Checked (Join-Path $BuildTools 'apksigner.bat') @('verify','--verbose',$signed)
    $apk = Join-Path $out (Split-Path -Leaf $signed)
    Move-Item -LiteralPath $signed -Destination $apk -Force
    $hash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $(Split-Path -Leaf $apk)" | Set-Content -LiteralPath (Join-Path $out 'SHA256SUMS.txt') -Encoding ascii
    Get-Item -LiteralPath $apk
} finally {
    $resolvedTemp = (Resolve-Path -LiteralPath $temp).Path
    if ($resolvedTemp.StartsWith($out.TrimEnd('\') + '\', [StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $resolvedTemp -Recurse -Force
    }
}
