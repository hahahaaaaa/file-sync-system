@echo off
chcp 65001 >nul
cd /d "%~dp0"
cd frontend
npm run dev
echo.
echo [Frontend] Process exited.
pause
