@echo off
setlocal
cd /d "%~dp0"
if not defined PORT set "PORT=18081"
if not exist "campus-trade.jar" (
  if not exist "target\campus-trade.jar" call build.cmd
  if not exist "target\campus-trade.jar" goto failed
  copy /Y "target\campus-trade.jar" "campus-trade.jar" >nul
)
echo CampusTrade - wait for "Started CampusTradeApplication", then open:
echo http://127.0.0.1:%PORT%/
echo Press Ctrl+C to stop.
java -jar "campus-trade.jar"
if errorlevel 1 goto failed
exit /b 0
:failed
echo Check Java 17+, the port, and README.md.
pause
exit /b 1
