@echo off
pwsh -NoProfile -ExecutionPolicy Bypass -File "%~dp0Run-Manual.ps1" %*
if errorlevel 1 pause