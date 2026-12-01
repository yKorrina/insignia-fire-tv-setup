@echo off
setlocal
cd /d "%~dp0"

rem First run: make a private Python setup in .venv so nothing gets installed system-wide
if not exist ".venv\ready" (
    echo First run, getting things ready. This takes a minute...
    py -3 -m venv .venv >nul 2>&1 || python -m venv .venv >nul 2>&1
    if not exist ".venv\Scripts\python.exe" (
        echo.
        echo Python isn't installed. Get it from https://www.python.org/downloads/
        echo and tick "Add python.exe to PATH" in the installer. Then run this again.
        echo.
        pause
        exit /b 1
    )
    ".venv\Scripts\python.exe" -m pip install --disable-pip-version-check -q -r scripts\requirements.txt
    if errorlevel 1 (
        echo Couldn't download what it needs. Check your internet and run this again.
        pause
        exit /b 1
    )
    echo ok> ".venv\ready"
)

".venv\Scripts\python.exe" scripts\tv.py %*

rem keep the window open when someone double clicks tv.bat
if "%~1"=="" pause
