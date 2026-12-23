#!/bin/sh
set -eu
cd "$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
command -v docker >/dev/null 2>&1 || { echo "Please install Docker and the Compose plugin."; exit 1; }
docker info >/dev/null 2>&1 || { echo "Please start Docker first."; exit 1; }
[ -f .env ] || cp .env.example .env
docker compose up --build -d --wait --wait-timeout 600
printf '\nReady. Open http://127.0.0.1:18080 (or WEB_PORT from .env).\n'
