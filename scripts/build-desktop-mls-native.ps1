# Manual Windows x64 MSVC build of the product SQLCipher engine and its JNI + CurrentUser DPAPI shim.
# Run from a Developer PowerShell for VS with JAVA_HOME and rustup Rust 1.91+; no CI or fallback.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$rustc = (& rustup which rustc).Trim()
if ($LASTEXITCODE -ne 0) { throw 'Select an active Rust toolchain (1.91+).' }
$cargo = (& rustup which cargo).Trim()
if ($LASTEXITCODE -ne 0) { throw 'Cargo is unavailable.' }
$target = ((& $rustc -vV) | Where-Object { $_ -match '^host: ' }) -replace '^host: ', ''
if ($target -ne 'x86_64-pc-windows-msvc' -or $env:PROCESSOR_ARCHITECTURE -ne 'AMD64') {
    throw 'This script requires an x64 MSVC toolchain and an x64 Windows host.'
}
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'include/jni.h')) -or
    -not (Test-Path (Join-Path $env:JAVA_HOME 'include/win32/jni_md.h'))) {
    throw 'JAVA_HOME must point to a JDK with JNI headers.'
}
$env:RUSTC = $rustc
$env:PATH = (Split-Path -Parent $rustc) + ';' + $env:PATH
$manifest = Join-Path $root 'core/mls-native/Cargo.toml'
if (-not (Test-Path (Join-Path $root 'core/mls-native/Cargo.lock'))) {
    Write-Host 'Creating an unreviewed lockfile; dependency/license audit still blocks release.'
    & $cargo generate-lockfile --manifest-path $manifest
    if ($LASTEXITCODE -ne 0) { throw 'Cargo lockfile generation failed.' }
}
& $cargo build --release --locked --manifest-path $manifest --target $target
if ($LASTEXITCODE -ne 0) { throw 'Rust SQLCipher build failed.' }
$libDir = Join-Path $root "core/mls-native/target/$target/release"
$engine = Join-Path $libDir 'metochat_mls_native.dll'
$importLib = Join-Path $libDir 'metochat_mls_native.dll.lib'
if (-not (Test-Path $engine) -or -not (Test-Path $importLib)) {
    throw 'Missing Rust MLS cdylib or its MSVC import library; do not build a stub.'
}
$output = Join-Path $root 'core/data/src/jvmMain/resources/metochat/mls-native/windows-x64'
New-Item -ItemType Directory -Force -Path $output | Out-Null
# Never package a stale manifest after a partial/failed rebuild.
Remove-Item -Force -ErrorAction SilentlyContinue (Join-Path $output 'sha256.txt')
$shim = Join-Path $output 'metochat_mls_jni.dll'
$include = Join-Path $env:JAVA_HOME 'include'
$winInclude = Join-Path $include 'win32'
$mlsInclude = Join-Path $root 'core/mls-native/include'
# MSVC's .obj/.exp files stay under the ignored Rust target directory, never the checkout root.
Push-Location $libDir
try {
    & cl.exe /nologo /LD /O2 /W4 /WX /I"$include" /I"$winInclude" /I"$mlsInclude" `
        (Join-Path $root 'core/mls-native/jni/metochat_mls_jni.c') `
        (Join-Path $root 'core/mls-native/jni/metochat_mls_win_dpapi.c') `
        /link "/LIBPATH:$libDir" 'metochat_mls_native.dll.lib' crypt32.lib "/OUT:$shim"
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $shim)) { throw 'MLS JNI/DPAPI shim build failed.' }
} finally { Pop-Location }
Copy-Item -Force $engine (Join-Path $output 'metochat_mls_native.dll')
$entries = @('metochat_mls_native.dll', 'metochat_mls_jni.dll') | ForEach-Object {
    $hash = (Get-FileHash -Algorithm SHA256 -Path (Join-Path $output $_)).Hash.ToLowerInvariant()
    "$hash  $_"
}
[System.IO.File]::WriteAllText((Join-Path $output 'sha256.txt'), ($entries -join "`n") + "`n",
    (New-Object System.Text.UTF8Encoding($false)))
Write-Host "Packaged MLS SQLCipher engine + JNI/CurrentUser DPAPI bridge: $output"
Write-Host 'Native output is gitignored. Before release: audit/sign artifacts, dependencies and licenses.'
