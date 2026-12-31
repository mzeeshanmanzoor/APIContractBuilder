@echo off
cd /d "%~dp0"
where java >nul 2>&1 || (echo Java 21 JDK is required. & exit /b 1)
where mvn >nul 2>&1 || (echo Apache Maven 3.9+ is required on PATH. & exit /b 1)
call mvn spring-boot:run
