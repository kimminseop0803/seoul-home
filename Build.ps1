param(
    [Parameter(Mandatory=$true)][string]$Jdk,
    [Parameter(Mandatory=$true)][string]$BuildTools,
    [Parameter(Mandatory=$true)][string]$AndroidJar,
    [Parameter(Mandatory=$true)][string]$Jsoup,
    [Parameter(Mandatory=$true)][string]$KeyStore,
    [Parameter(Mandatory=$true)][string]$OutputApk
)
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = (Resolve-Path -LiteralPath $Jdk).Path
$JdkBin = Join-Path $env:JAVA_HOME bin
$BuildTools = (Resolve-Path -LiteralPath $BuildTools).Path
$AndroidJar = (Resolve-Path -LiteralPath $AndroidJar).Path
$Jsoup = (Resolve-Path -LiteralPath $Jsoup).Path
$KeyStore = (Resolve-Path -LiteralPath $KeyStore).Path
$OutputApk = [IO.Path]::GetFullPath($OutputApk)
function Run([string]$Program, [string[]]$Parameters) {
    & $Program @Parameters
    if ($LASTEXITCODE -ne 0) { throw "Failed: $Program ($LASTEXITCODE)" }
}
if (-not $env:SEOULHOME_KEY_PASSWORD) { throw 'Set SEOULHOME_KEY_PASSWORD before signing.' }
$temp = Join-Path ([IO.Path]::GetTempPath()) ('seoul-home-' + [Guid]::NewGuid())
New-Item -ItemType Directory -Path $temp,"$temp/gen","$temp/classes","$temp/dex","$temp/jsoup" | Out-Null
try {
    $manifest = Join-Path $PSScriptRoot AndroidManifest.xml
    $resources = Join-Path $PSScriptRoot res
    $assets = Join-Path $PSScriptRoot assets
    Run "$BuildTools/aapt2.exe" @('compile','--dir',$resources,'-o',"$temp/resources.zip")
    Run "$BuildTools/aapt2.exe" @('link','-o',"$temp/base.apk",'--manifest',$manifest,'-I',$AndroidJar,'--java',"$temp/gen",'-A',$assets,"$temp/resources.zip")
    $sources = @((Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot src),"$temp/gen" -Recurse -Filter '*.java').FullName)
    Run "$JdkBin/javac.exe" (@('--release','8','-encoding','UTF-8','-cp',"$AndroidJar;$Jsoup",'-d',"$temp/classes") + $sources)
    Push-Location -LiteralPath "$temp/jsoup"
    try { Run "$JdkBin/jar.exe" @('xf',$Jsoup,'org','META-INF/LICENSE','META-INF/NOTICE') }
    finally { Pop-Location }
    Run "$JdkBin/jar.exe" @('cf',"$temp/dependency.jar",'-C',"$temp/jsoup",'org')
    Run "$JdkBin/jar.exe" @('cf',"$temp/code.jar",'-C',"$temp/classes",'.')
    Run "$BuildTools/d8.bat" @('--release','--min-api','26','--lib',$AndroidJar,'--output',"$temp/dex","$temp/code.jar","$temp/dependency.jar")
    Run "$JdkBin/jar.exe" @('uf',"$temp/base.apk",'-C',"$temp/dex",'classes.dex')
    Run "$BuildTools/zipalign.exe" @('-f','-p','4',"$temp/base.apk","$temp/aligned.apk")
    Run "$BuildTools/apksigner.bat" @('sign','--ks',$KeyStore,'--ks-key-alias','seoulhome','--ks-pass','env:SEOULHOME_KEY_PASSWORD','--key-pass','env:SEOULHOME_KEY_PASSWORD','--out',$OutputApk,"$temp/aligned.apk")
    Run "$BuildTools/apksigner.bat" @('verify','--print-certs',$OutputApk)
} finally {
    $resolved = (Resolve-Path -LiteralPath $temp).Path
    $expected = [IO.Path]::GetFullPath($temp)
    if ($resolved -eq $expected -and (Split-Path $resolved -Leaf) -like 'seoul-home-*') {
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
