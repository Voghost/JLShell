@echo off
setlocal EnableExtensions DisableDelayedExpansion
pushd "%~dp0" || exit /b 2
set "JAVA=runtime\bin\java.exe"
set "CP=probe.jar;app\app\jlshell-app-bundled.jar"
set "FLAGS=-Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8"
set "FLAGS=%FLAGS% -Xms32m -Xmx512m -XX:+UseG1GC -XX:+UseCompactObjectHeaders --enable-native-access=ALL-UNNAMED --add-exports=java.desktop/sun.swing=ALL-UNNAMED --add-opens=java.desktop/sun.swing=ALL-UNNAMED --add-opens=java.desktop/javax.swing=ALL-UNNAMED -Djlshell.ui.preview=true -Djlshell.ui.renderer=swing"
set "OUT=results-%RANDOM%-%RANDOM%"
set "HOME_DIR=%TEMP%\JLShell-%OUT%"
mkdir "%OUT%" || exit /b 2
mkdir "%HOME_DIR%" || exit /b 2
echo Running local UI tests. Leave this desktop unlocked and in the foreground.
echo Results: %OUT%
set "RC=0"
set "FAILED="
set "CHECK=3"
if /I "%~1"=="--snap" (
    echo Follow the instructions in the workbench window. Test solid and glass modes.
    set "CHECK=--snap"
    goto workbench
)
for %%N in (1 2 3) do (
    echo Startup %%N of 3
    "%JAVA%" %FLAGS% "-Duser.home=%HOME_DIR%\startup" -cp "%CP%" com.jlshell.app.DesktopStartupSmokeTest$Probe > "%HOME_DIR%\startup-%%N.log" 2>&1
    if errorlevel 1 set "RC=2"
    findstr /C:"operation=startup subject=desktop " /C:"DESKTOP_STARTUP_READY" "%HOME_DIR%\startup-%%N.log" > "%OUT%\startup-%%N.txt"
    findstr /C:"DESKTOP_STARTUP_READY" "%OUT%\startup-%%N.txt" >nul || set "RC=2"
)
:workbench
for %%M in (solid glass) do (
    echo Workbench - %%M
    "%JAVA%" %FLAGS% "-Duser.home=%HOME_DIR%\%%M" -cp "%CP%" com.jlshell.app.WindowsWorkbenchProbe "%OUT%\%%M" %%M %CHECK% > "%OUT%\%%M.log" 2>&1
    if errorlevel 2 (
        set "RC=2"
    ) else if errorlevel 1 (
        set "FAILED=1"
    )
)
if "%RC%"=="0" if defined FAILED set "RC=1"
> "%OUT%\exit-code.txt" echo %RC%
echo Finished. Exit code %RC%.
popd
exit /b %RC%
