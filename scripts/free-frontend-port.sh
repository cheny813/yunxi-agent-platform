#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 2 ]]; then
  echo "usage: $0 <port> <comma-separated-markers>" >&2
  exit 2
fi

PORT="$1"
MARKERS="$2"
HELPER_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if ! command -v lsof >/dev/null 2>&1 && ! command -v fuser >/dev/null 2>&1 && command -v powershell.exe >/dev/null 2>&1; then
  PS_SCRIPT="$HELPER_DIR/free-frontend-port.ps1"
  if command -v cygpath >/dev/null 2>&1; then
    PS_SCRIPT="$(cygpath -w "$PS_SCRIPT")"
  fi
  exec powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$PS_SCRIPT" -Port "$PORT" -Markers "$MARKERS"
fi

pids=()
if command -v lsof >/dev/null 2>&1; then
  while IFS= read -r owner_pid; do
    [[ -n "$owner_pid" ]] && pids+=("$owner_pid")
  done < <(lsof -nP -tiTCP:"$PORT" -sTCP:LISTEN 2>/dev/null || true)
elif command -v fuser >/dev/null 2>&1; then
  read -r -a pids <<< "$(fuser -n tcp "$PORT" 2>/dev/null || true)"
else
  echo "[port-guard] 无法检查端口 $PORT：缺少 lsof / fuser / powershell.exe" >&2
  exit 1
fi

if [[ ${#pids[@]} -eq 0 ]]; then
  exit 0
fi

IFS=',' read -r -a markers <<< "$MARKERS"
for owner_pid in "${pids[@]}"; do
  command_line="$(ps -p "$owner_pid" -o command= 2>/dev/null || true)"
  owned_by_this_frontend=false
  for marker in "${markers[@]}"; do
    [[ -z "$marker" ]] && continue
    if [[ "$command_line" == *"$marker"* ]]; then
      owned_by_this_frontend=true
      break
    fi
  done

  if [[ "$owned_by_this_frontend" != true ]]; then
    echo "[port-guard] 端口 $PORT 被非本仓前端进程 PID $owner_pid 占用；未停止。命令行：$command_line" >&2
    exit 1
  fi

  echo "[port-guard] 端口 $PORT 被本仓前端进程 PID $owner_pid 占用，正在停止..."
  kill -TERM "$owner_pid" 2>/dev/null || true
  for _ in 1 2 3 4 5; do
    kill -0 "$owner_pid" 2>/dev/null || break
    sleep 1
  done
  if kill -0 "$owner_pid" 2>/dev/null; then
    kill -KILL "$owner_pid" 2>/dev/null || true
  fi
done

exit 0
