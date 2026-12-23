@echo off
setlocal
pushd "%~dp0"
set "DOCKER_COMMAND=docker"
where docker >nul 2>&1
if errorlevel 1 (
  if exist "%LOCALAPPDATA%\Programs\DockerDesktop\resources\bin\docker.exe" (
    set "DOCKER_COMMAND=%LOCALAPPDATA%\Programs\DockerDesktop\resources\bin\docker.exe"
  ) else (
    if exist "%ProgramFiles%\Docker\Docker\resources\bin\docker.exe" (
      set "DOCKER_COMMAND=%ProgramFiles%\Docker\Docker\resources\bin\docker.exe"
    ) else (
      echo Please install Docker Desktop first.
      pause
      exit /b 1
    )
  )
)
"%DOCKER_COMMAND%" info >nul 2>&1
if errorlevel 1 (
  echo Please start Docker Desktop first.
  pause
  exit /b 1
)
if not exist ".env" copy ".env.example" ".env" >nul
"%DOCKER_COMMAND%" compose up --build -d --wait --wait-timeout 600
if errorlevel 1 (
  echo Startup failed. Run docker compose logs to inspect the error.
  pause
  exit /b 1
)
echo Ready: http://127.0.0.1:18080 or WEB_PORT from .env
popd
