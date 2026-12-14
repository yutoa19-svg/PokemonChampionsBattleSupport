@echo off
setlocal

set PYTHONIOENCODING=utf-8
set REPO_DIR=C:\dev\PokemonChampionsBattleSupport
set COLLECTOR_DIR=%REPO_DIR%\collector
set LOG_FILE=%COLLECTOR_DIR%\work\daily_run.log
set META_FILE=%REPO_DIR%\app\src\main\assets\meta_priors.json

if not exist "%COLLECTOR_DIR%\work" mkdir "%COLLECTOR_DIR%\work"

echo ================================================== >> "%LOG_FILE%"
echo [%date% %time%] Daily update start >> "%LOG_FILE%"

cd /d "%REPO_DIR%"

python generate_meta_priors.py >> "%LOG_FILE%" 2>&1
if errorlevel 1 goto :ERR_GEN

if not exist "%META_FILE%" goto :ERR_MISSING

for %%A in ("%META_FILE%") do set FILE_SIZE=%%~zA
if %FILE_SIZE% LSS 10000 goto :ERR_SMALL

git add app/src/main/assets/meta_priors.json >> "%LOG_FILE%" 2>&1
git diff --cached --quiet
if errorlevel 1 goto :DO_PUSH

echo [%date% %time%] No changes, skipped push >> "%LOG_FILE%"
goto :END

:DO_PUSH
git commit -m "chore: auto-update meta_priors.json" >> "%LOG_FILE%" 2>&1
git push origin main >> "%LOG_FILE%" 2>&1
if errorlevel 1 goto :ERR_PUSH
echo [%date% %time%] GitHub push completed >> "%LOG_FILE%"
goto :END

:ERR_GEN
echo [%date% %time%] ERROR: generate_meta_priors.py failed >> "%LOG_FILE%"
goto :END

:ERR_MISSING
echo [%date% %time%] ERROR: meta_priors.json not found >> "%LOG_FILE%"
goto :END

:ERR_SMALL
echo [%date% %time%] ERROR: file too small (%FILE_SIZE% bytes), aborted >> "%LOG_FILE%"
goto :END

:ERR_PUSH
echo [%date% %time%] ERROR: git push failed >> "%LOG_FILE%"
goto :END

:END
echo [%date% %time%] Daily update end >> "%LOG_FILE%"
endlocal
