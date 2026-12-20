@echo off
cd /d "%~dp0"
if exist "tmp\line\node_modules\tunnelmole\dist\src\index.js" if exist "tmp\line\node_modules\qrcode\package.json" goto start
where npm.cmd >nul 2>nul
if errorlevel 1 goto start
if not exist "tmp\line" mkdir "tmp\line"
copy /y "scripts\line\package.json" "tmp\line\package.json" >nul
copy /y "scripts\line\package-lock.json" "tmp\line\package-lock.json" >nul
call npm.cmd ci --prefix tmp\line --ignore-scripts --no-audit --no-fund --fetch-retries=1
:start
python scripts\share.py --public
pause
