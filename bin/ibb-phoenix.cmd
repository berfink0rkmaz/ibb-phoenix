@echo off
setlocal

set "PHOENIX_CLI_JAR=%~dp0..\target\ibb-phoenix.jar"

if not exist "%PHOENIX_CLI_JAR%" (
    echo ibb-phoenix.jar was not found. Run "mvn package" first. 1>&2
    exit /b 1
)

java -jar "%PHOENIX_CLI_JAR%" %*
exit /b %ERRORLEVEL%
