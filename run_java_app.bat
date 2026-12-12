@echo off
title TRANSITX - Real-Time Bus Tracking & ETA System
echo ====================================================================
echo  TRANSITX - REAL-TIME BUS TRACKING AND ETA SYSTEM
echo  College Bus Fleet + School and PU Bus Fleet
echo  Backend: Java 26 / Spring Boot 4 / MySQL 8.0
echo  Frontend: Leaflet.js / OpenStreetMap / HTML5 Geolocation API
echo ====================================================================
echo.
cd /d "%~dp0"

echo [1/3] Checking port 5000 and closing any stale instances...
for /f "tokens=5" %%a in ('netstat -aon ^| findstr :5000 ^| findstr LISTENING') do (
    echo Terminating stale process PID %%a on port 5000...
    taskkill /f /pid %%a >nul 2>&1
)

echo [2/3] Scheduling browser to automatically open Main Portal once server is ready...
start "" powershell -NoProfile -WindowStyle Hidden -Command "for ($i=0; $i -lt 40; $i++) { try { $r = Invoke-WebRequest -Uri 'http://localhost:5000/' -UseBasicParsing -TimeoutSec 1; if ($r.StatusCode -eq 200) { Start-Process 'http://localhost:5000/'; break; } } catch {} Start-Sleep -Seconds 1; }"

echo [3/3] Starting Spring Boot Server on http://localhost:5000/ ...
call mvnw.cmd spring-boot:run
pause
