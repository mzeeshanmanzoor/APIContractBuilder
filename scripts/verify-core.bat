@echo off
setlocal
cd /d "%~dp0.."
set "CHECK_DIR=%TEMP%\contractbuilder-check-%RANDOM%"
mkdir "%CHECK_DIR%"
javac -d "%CHECK_DIR%" src\main\java\com\contractbuilder\core\SourceScanner.java src\main\java\com\contractbuilder\core\ContractDiff.java src\main\java\com\contractbuilder\core\ContractQuality.java src\main\java\com\contractbuilder\core\ResponseAnalyzer.java src\main\java\com\contractbuilder\core\GitHubCoordinates.java src\main\java\com\contractbuilder\core\RepositoryArchive.java src\main\java\com\contractbuilder\core\GitHubTransport.java src\main\java\com\contractbuilder\core\LocalFolders.java src\main\java\com\contractbuilder\core\RuntimeMappingCompare.java src\main\java\com\contractbuilder\core\ReviewPlanner.java src\main\java\com\contractbuilder\core\AiHttpTransport.java src\main\java\com\contractbuilder\core\AiResponseText.java scripts\AiTransportSmokeTest.java scripts\Milestone5SmokeTest.java scripts\CoreSmokeTest.java scripts\AdvancedSmokeTest.java scripts\GitHubSmokeTest.java scripts\RuntimeMappingSmokeTest.java
if errorlevel 1 goto fail
java -cp "%CHECK_DIR%" CoreSmokeTest
if errorlevel 1 goto fail
java -cp "%CHECK_DIR%" AdvancedSmokeTest
if errorlevel 1 goto fail
java -cp "%CHECK_DIR%" GitHubSmokeTest
if errorlevel 1 goto fail
java -cp "%CHECK_DIR%" Milestone5SmokeTest
if errorlevel 1 goto fail
java -cp "%CHECK_DIR%" AiTransportSmokeTest
if errorlevel 1 goto fail
java -cp "%CHECK_DIR%" RuntimeMappingSmokeTest
if errorlevel 1 goto fail
rmdir /s /q "%CHECK_DIR%"
exit /b 0
:fail
rmdir /s /q "%CHECK_DIR%"
exit /b 1
