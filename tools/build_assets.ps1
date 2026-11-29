$ErrorActionPreference = "Stop"

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$managed = Join-Path $root "managed"
$stageProj = Join-Path $root "tools\StageAssets\StageAssets.csproj"
$assetsRoot = Join-Path $root "app\src\main\assets"
$bootstrapOut = Join-Path $assetsRoot "bootstrap"
$nativeAssetsOut = Join-Path $assetsRoot "native\arm64-v8a"
$bclZipOut = Join-Path $assetsRoot "bcl.zip"
$nuget = if ($env:NUGET_PACKAGES) { $env:NUGET_PACKAGES } else { Join-Path $env:USERPROFILE ".nuget\packages" }

New-Item -ItemType Directory -Force $assetsRoot | Out-Null
New-Item -ItemType Directory -Force $bootstrapOut | Out-Null
New-Item -ItemType Directory -Force $nativeAssetsOut | Out-Null

Write-Host "Restoring StageAssets NuGet packages..."
dotnet restore $stageProj --verbosity minimal
if ($LASTEXITCODE -ne 0) { throw "dotnet restore StageAssets failed" }

Get-ChildItem $bootstrapOut -Filter "*.dll" | Remove-Item -Force

Write-Host "Building AssemblyStore & SMAPI.LspBootstrap..."
dotnet build (Join-Path $managed "SMAPI.LspBootstrap\SMAPI.LspBootstrap.csproj") -c Release --verbosity minimal
if ($LASTEXITCODE -ne 0) { throw "dotnet build SMAPI.LspBootstrap failed" }

$binDir = Join-Path $managed "SMAPI.LspBootstrap\bin\Release\net9.0"

# 1. Core bootstrap + AssemblyStore + Cecil + K4os.Compression.LZ4 from build output
Get-ChildItem $binDir -Filter "*.dll" | ForEach-Object {
    Copy-Item $_.FullName (Join-Path $bootstrapOut $_.Name) -Force
}

# 2. Exact SMAPI-Android-Launcher SharedLibs (0Harmony 2.4.2 + MonoMod 1.3.1 / 25.0.9 for .NET 9 Mono ARM64)
Get-ChildItem (Join-Path $managed "SharedLibs") -Filter "*.dll" | ForEach-Object {
    Copy-Item $_.FullName (Join-Path $bootstrapOut $_.Name) -Force
}

# 3. Managed SkiaSharp 2.88.9 + Newtonsoft.Json 13.0.3 + Mono.Cecil satellites (Mdb/Pdb/Rocks)
$skiaManaged = Join-Path $nuget "skiasharp\2.88.9\lib\net6.0\SkiaSharp.dll"
$newtonsoft = Join-Path $nuget "newtonsoft.json\13.0.3\lib\net6.0\Newtonsoft.Json.dll"
foreach ($requiredFile in @($skiaManaged, $newtonsoft)) {
    if (-not (Test-Path $requiredFile)) { throw "Missing restored package file: $requiredFile" }
}
Copy-Item $skiaManaged $bootstrapOut -Force
Copy-Item $newtonsoft $bootstrapOut -Force
foreach ($cecilSat in @("Mono.Cecil.Mdb.dll", "Mono.Cecil.Pdb.dll", "Mono.Cecil.Rocks.dll")) {
    $src = Join-Path $nuget "mono.cecil\0.11.6\lib\netstandard2.0\$cecilSat"
    if (Test-Path $src) {
        Copy-Item $src $bootstrapOut -Force
    }
}

# 4. Stage libSkiaSharp.so (4KB LOAD align) inside assets/native/arm64-v8a instead of jniLibs/
# so module APK keeps pure 16KB ZIP + ELF alignment while Stardew dlopens it after extraction.
$skiaSo = Join-Path $nuget "skiasharp.nativeassets.android\2.88.9\runtimes\android-arm64\native\libSkiaSharp.so"
if (-not (Test-Path $skiaSo)) { throw "Missing libSkiaSharp.so: $skiaSo" }
Copy-Item $skiaSo (Join-Path $nativeAssetsOut "libSkiaSharp.so") -Force

# 5. Pack untrimmed .NET 9.0.8 Mono android-arm64 BCL assemblies into assets/bcl.zip
$monoRuntimeRoot = Join-Path $nuget "microsoft.netcore.app.runtime.mono.android-arm64\9.0.8\runtimes\android-arm64"
$monoNativeDir = Join-Path $monoRuntimeRoot "native"
$monoLibDir = Join-Path $monoRuntimeRoot "lib\net9.0"
if (-not (Test-Path $monoNativeDir) -or -not (Test-Path $monoLibDir)) {
    throw "Missing Mono android-arm64 9.0.8 runtime under $monoRuntimeRoot"
}

$bclDlls = @(
    Get-ChildItem $monoNativeDir -Filter "*.dll" -File
    Get-ChildItem $monoLibDir -Filter "*.dll" -File
) | Sort-Object Name -Unique
if ($bclDlls.Count -lt 150 -or -not ($bclDlls.Name -contains "System.Private.CoreLib.dll")) {
    throw "Unexpected BCL assembly count ($($bclDlls.Count)) under $monoRuntimeRoot"
}

$tmpBclZip = "$bclZipOut.tmp"
if (Test-Path $tmpBclZip) { Remove-Item $tmpBclZip -Force }
$fs = [System.IO.File]::Create($tmpBclZip)
try {
    $zip = New-Object System.IO.Compression.ZipArchive($fs, [System.IO.Compression.ZipArchiveMode]::Create, $false)
    try {
        foreach ($dll in $bclDlls) {
            [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
                $zip,
                $dll.FullName,
                $dll.Name,
                [System.IO.Compression.CompressionLevel]::Optimal
            ) | Out-Null
        }
    } finally {
        $zip.Dispose()
    }
} finally {
    $fs.Dispose()
}
Move-Item $tmpBclZip $bclZipOut -Force

Write-Host "Staged bcl.zip ($($bclDlls.Count) assemblies), libSkiaSharp.so, and bootstrap assemblies in ${bootstrapOut}:"
(Get-ChildItem $bootstrapOut -Filter "*.dll").Name | Sort-Object
