@echo off
setlocal EnableExtensions EnableDelayedExpansion

:: ============================================
:: Crawler Chrome Daemon
:: - Auto find Chrome
:: - SOCKS5 proxy
:: - Remote CDP expose
:: - Auto restart Chrome
:: ============================================

:: -------------------------------
:: Config
:: -------------------------------

set "USER_DATA_DIR=<chrome-profile-path>"

set "CDP_PORT=9222"
set "CDP_BIND_ADDRESS=127.0.0.1"
set "CDP_PUBLIC_ADDRESS=<server-public-ip>"

set "CDP_ALLOWED_REMOTE=<allowed-remote-ip>"
set "CDP_FIREWALL_RULE=Crawler Chrome CDP 9222"

set "START_URL_UAA=https://www.uaa.com"
set "START_URL_001=https://www.sis001.com"

set "PROXY_SERVER=socks5://127.0.0.1:10808"
set "PROXY_BYPASS=<-loopback>"

:: -------------------------------
:: Require administrator
:: -------------------------------

net session >nul 2>&1
if errorlevel 1 (
    echo.
    echo [ERROR] Please run this script as Administrator.
    echo.
    pause
    exit /b 1
)

:: -------------------------------
:: Find Chrome
:: -------------------------------

set "CHROME_EXE="

if exist "C:\Program Files\Google\Chrome\Application\chrome.exe" (
    set "CHROME_EXE=C:\Program Files\Google\Chrome\Application\chrome.exe"
)

if not defined CHROME_EXE if exist "C:\Program Files (x86)\Google\Chrome\Application\chrome.exe" (
    set "CHROME_EXE=C:\Program Files (x86)\Google\Chrome\Application\chrome.exe"
)

if not defined CHROME_EXE if exist "%LOCALAPPDATA%\Google\Chrome\Application\chrome.exe" (
    set "CHROME_EXE=%LOCALAPPDATA%\Google\Chrome\Application\chrome.exe"
)

if not defined CHROME_EXE (
    for /f "delims=" %%i in ('where chrome.exe 2^>nul') do (
        if not defined CHROME_EXE (
            set "CHROME_EXE=%%i"
        )
    )
)

if not defined CHROME_EXE (
    echo.
    echo [ERROR] Chrome not found.
    echo.
    pause
    exit /b 1
)

:: -------------------------------
:: Create profile directory
:: -------------------------------

if not exist "%USER_DATA_DIR%" (
    mkdir "%USER_DATA_DIR%"
)

:: -------------------------------
:: Cleanup old portproxy
:: -------------------------------

echo.
echo [INFO] Cleaning old portproxy...

netsh interface portproxy delete v4tov4 ^
    listenaddress=%CDP_PUBLIC_ADDRESS% ^
    listenport=%CDP_PORT% >nul 2>&1

:: -------------------------------
:: Create new portproxy
:: -------------------------------

echo [INFO] Creating portproxy...

netsh interface portproxy add v4tov4 ^
    listenaddress=%CDP_PUBLIC_ADDRESS% ^
    listenport=%CDP_PORT% ^
    connectaddress=127.0.0.1 ^
    connectport=%CDP_PORT%

if errorlevel 1 (
    echo.
    echo [ERROR] Failed to create portproxy.
    echo.
    pause
    exit /b 1
)

:: -------------------------------
:: Firewall rule
:: -------------------------------

echo [INFO] Configuring firewall...

echo [INFO] Configuring firewall...

powershell -NoProfile -ExecutionPolicy Bypass -Command "Remove-NetFirewallRule -DisplayName '%CDP_FIREWALL_RULE%' -ErrorAction SilentlyContinue; New-NetFirewallRule -DisplayName '%CDP_FIREWALL_RULE%' -Direction Inbound -Action Allow -Protocol TCP -LocalAddress '%CDP_PUBLIC_ADDRESS%' -LocalPort %CDP_PORT% -RemoteAddress '%CDP_ALLOWED_REMOTE%' -Profile Any | Out-Null"

:: -------------------------------
:: Verify portproxy
:: -------------------------------

echo.
echo ========================================
echo Portproxy Status
echo ========================================

netsh interface portproxy show all

echo.
echo ========================================
echo Chrome Crawler Daemon
echo ========================================
echo Chrome  : %CHROME_EXE%
echo Profile : %USER_DATA_DIR%
echo Proxy   : %PROXY_SERVER%
echo CDP     : http://%CDP_PUBLIC_ADDRESS%:%CDP_PORT%
echo ========================================
echo.

:: ============================================
:: Main loop
:: ============================================

:loop

echo [%date% %time%] Starting Chrome...

:: -------------------------------
:: Kill old Chrome
:: -------------------------------

@REM taskkill /f /im chrome.exe >nul 2>&1

timeout /t 2 /nobreak >nul

:: -------------------------------
:: Remove singleton locks
:: -------------------------------

del /f /q "%USER_DATA_DIR%\SingletonLock" >nul 2>&1
del /f /q "%USER_DATA_DIR%\SingletonSocket" >nul 2>&1
del /f /q "%USER_DATA_DIR%\SingletonCookie" >nul 2>&1

:: -------------------------------
:: Start Chrome
:: -------------------------------

start "" /wait "%CHROME_EXE%" ^
    --remote-debugging-address=%CDP_BIND_ADDRESS% ^
    --remote-debugging-port=%CDP_PORT% ^
    --remote-allow-origins=* ^
    --user-data-dir="%USER_DATA_DIR%" ^
    --no-first-run ^
    --no-default-browser-check ^
    --disable-features=Translate,OptimizationHints,MediaRouter ^
    --proxy-server="%PROXY_SERVER%" ^
    --proxy-bypass-list="%PROXY_BYPASS%" ^
    "%START_URL_UAA%" ^
    "%START_URL_001%"

echo.
echo [%date% %time%] Chrome exited.
echo [INFO] Restarting in 2 seconds...
echo.

timeout /t 2 /nobreak >nul

goto loop