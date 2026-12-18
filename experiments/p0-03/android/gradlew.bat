@echo off
call "%~dp0..\..\..\android\gradlew.bat" %*
exit /b %ERRORLEVEL%
