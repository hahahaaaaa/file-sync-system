@echo off
chcp 65001 >nul
cd /d "%~dp0"
cd backend
call "D:\apache-maven-3.9.11\bin\mvn.cmd" spring-boot:run
echo.
echo [Backend] Process exited.
pause
