@echo off
rem Run TuneMatch (matches between search settings in tool\tune.json) in the background.
rem   tool\run_tune.bat         ... start, or continue from the last finished game
rem   tool\run_tune.bat stop    ... stop after the current game
rem   tool\run_tune.bat show    ... show the results so far
rem The records are in tool\build\fight\tune (summary.txt, run.log).
rem Do not run A000All at the same time: both use the GPU.
setlocal
cd /d "%~dp0.."
set "OUT=tool\build\fight\tune"
if /i "%~1"=="stop" (
    if not exist "%OUT%" (
        echo Not started yet.
        exit /b 1
    )
    type nul > "%OUT%\stop"
    echo It will stop after the current game.
    exit /b 0
)
if /i "%~1"=="show" (
    if not exist "%OUT%\summary.txt" (
        echo No finished game yet.
        exit /b 1
    )
    powershell -NoProfile -Command "[Console]::OutputEncoding = [Text.Encoding]::UTF8; Get-Content -Encoding UTF8 '%OUT%\summary.txt'"
    exit /b
)
if not exist "tool\build\libs\tool.jar" (
    echo Build first: gradlew :tool:jar :tool:copyRuntimeLibs
    exit /b 1
)
start "TuneMatch" /min wsl.exe -e bash tool/src/run_tune.sh %*
echo Started. Use "tool\run_tune.bat show" to see the results.
