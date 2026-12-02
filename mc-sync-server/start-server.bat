@echo off
echo === YC_MCSync Relay Server v0.5.0 ===
echo Listening on port 8080 (configurable in application.properties)
echo.
java -Xmx256m -jar mc-sync-server-0.5.0.jar
pause
