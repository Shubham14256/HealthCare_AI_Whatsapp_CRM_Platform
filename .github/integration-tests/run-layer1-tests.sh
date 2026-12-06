#!/usr/bin/env bash
set -uo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
service_dir="$repo_root/shubhstra-reminder-service"

if ! command -v docker >/dev/null 2>&1 || ! docker info >/dev/null 2>&1; then
  echo "ERROR: Docker is not available or the daemon is not running."
  echo "❌ Layer 1 integration tests FAILED"
  exit 1
fi

if ! command -v mvn >/dev/null 2>&1; then
  echo "ERROR: Maven is not installed or is not on PATH."
  echo "❌ Layer 1 integration tests FAILED"
  exit 1
fi

if (cd "$service_dir" && mvn -B -Pintegration-tests test-compile failsafe:integration-test failsafe:verify); then
  echo "✅ Layer 1 integration tests PASSED"
  exit 0
else
  test_exit=$?
  echo "❌ Layer 1 integration tests FAILED"
  exit "$test_exit"
fi
