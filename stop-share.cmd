@echo off
cd /d "%~dp0"
if exist "tmp\share\" echo stop> "tmp\share\stop"
