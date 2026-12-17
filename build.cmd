@echo off
setlocal
cd /d "%~dp0web"
call npm.cmd ci --no-audit --no-fund
if errorlevel 1 exit /b 1
call npm.cmd run build
if errorlevel 1 exit /b 1
cd ..
call mvnw.cmd -B -ntp clean package
if errorlevel 1 exit /b 1
copy /Y "target\campus-trade.jar" "campus-trade.jar" >nul
if errorlevel 1 exit /b 1
echo Built campus-trade.jar
