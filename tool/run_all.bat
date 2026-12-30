@echo off
rem Run A000All from a terminal (cmd or PowerShell), without Android Studio.
rem   tool\run_all.bat         ... from the beginning
rem   tool\run_all.bat A003    ... from A003DBDivide
rem The programs write UTF-8. The console code page is 932 on Japanese Windows,
rem so it is switched to UTF-8 here; otherwise Japanese text is garbled.
rem Keras redraws its progress bar with CR, and PowerShell reads each CR as a new line.
rem So the bar is redrawn on one line here, and logged once a minute.
rem The log is written to the folder of app.db.tmp in config.properties.
setlocal
cd /d "%~dp0.."

if not defined JAVA_HOME (
    for /d %%d in ("%USERPROFILE%\.gradle\jdks\*-21-*") do set "JAVA_HOME=%%d"
)
if not exist "%JAVA_HOME%\bin\java.exe" (
    echo JDK 21 was not found. Set JAVA_HOME and try again.
    exit /b 1
)

if not defined RUN_ALL_TASK set "RUN_ALL_TASK=:tool:runAll"
set "RUN_ALL_ARG="
if not "%~1"=="" set "RUN_ALL_ARG=-PallFrom=%~1"

powershell -NoProfile -Command "[Console]::OutputEncoding = [Text.Encoding]::UTF8; $dir = (Get-Content -Encoding UTF8 'app\src\main\assets\config.properties' | Where-Object { $_ -match '^\s*app\.db\.tmp\s*=' } | Select-Object -Last 1) -replace '^[^=]*=\s*', ''; if (-not $dir) { Write-Host 'app.db.tmp was not found in config.properties.'; exit 1 }; New-Item -ItemType Directory -Force $dir.Trim() | Out-Null; $log = Join-Path (Resolve-Path $dir.Trim()).Path ('runAll_' + (Get-Date -Format 'yyyyMMdd_HHmmss') + '.log'); Write-Host ('log: ' + $log); $a = @($env:RUN_ALL_TASK, '--console=plain') + @($env:RUN_ALL_ARG | Where-Object { $_ }); $cr = [string][char]13; $esc = [string][char]27 + '\[[0-9;]*m'; $w = New-Object IO.StreamWriter($log, $false, [Text.Encoding]::Unicode); $w.AutoFlush = $true; $bar = $false; $last = [DateTime]::MinValue; & .\gradlew.bat $a | ForEach-Object { $s = ([string]$_).Replace([string][char]8, ''); $p = $s -replace $esc, ''; if ($p -match '^\s*(\d+)/(\d+) .*/step( - \w+: [-+.\de]+)*\s*$') { $p = ($p -replace ([string][char]0x2501 + '+ *'), '').TrimEnd(); $end = $Matches[1] -eq $Matches[2]; Write-Host -NoNewline ($cr + $p.PadRight(78)); $bar = $true; if ($end -or (([DateTime]::Now - $last).TotalSeconds -ge 60)) { $w.WriteLine($p); $last = [DateTime]::Now } } elseif ($bar -and ($p.Trim() -eq '')) { } else { if ($bar) { Write-Host ''; $bar = $false }; Write-Host $s; $w.WriteLine($p) } }; $code = $LASTEXITCODE; $w.Close(); exit $code"
exit /b %ERRORLEVEL%
