@echo off
setlocal
cd /d "%~dp0"

REM =====================================================================
REM  JDK 21 is required (Spring Boot 3.5). The default java on this machine
REM  is 1.8, so we point to the JDK bundled with IntelliJ IDEA.
REM  If you move the project to another PC, change the line below.
REM =====================================================================
set "JAVA_HOME=D:\AppGallery\Downloads\IntelliJ IDEA 2025.1.1.1\jbr"

if not exist "%JAVA_HOME%\bin\java.exe" goto :no_jdk
set "PATH=%JAVA_HOME%\bin;%PATH%"

echo ============================================
echo   Ops Agent - local demo
echo ============================================
echo   JDK : %JAVA_HOME%
echo   URL : http://localhost:8080
echo ============================================
echo.

if exist "target\ops-agent-0.0.1-SNAPSHOT.jar" goto :run

echo [1/2] Jar not found, building with Maven (first run only) ...
echo.
set "MVN=mvn"
where mvn >nul 2>nul || set "MVN=D:\Microsoft Edge\apache-maven-3.9.16\bin\mvn.cmd"
call %MVN% -s settings.xml -DskipTests package
if errorlevel 1 goto :build_fail

:run
echo [2/2] Starting ... browser will open in about 12 seconds.
echo       To stop: press Ctrl+C, or just close this window.
echo.
if not "%NO_BROWSER%"=="1" start "" cmd /c "timeout /t 12 /nobreak >nul && start http://localhost:8080"
java -jar "target\ops-agent-0.0.1-SNAPSHOT.jar" %*

echo.
echo Server stopped.
pause
exit /b 0

:no_jdk
echo [ERROR] JDK 21 not found at:
echo         %JAVA_HOME%
echo.
echo Open this file with Notepad and fix the JAVA_HOME line.
echo Hint: IntelliJ IDEA ships one in its "jbr" folder.
echo.
pause
exit /b 1

:build_fail
echo.
echo [ERROR] Maven build failed. Check the messages above.
pause
exit /b 1
