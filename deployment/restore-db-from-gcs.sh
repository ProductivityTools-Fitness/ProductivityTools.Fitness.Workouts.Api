#!/usr/bin/env bash
set -euo pipefail

# Restores the local PostgreSQL database from the daily Cloud SQL export in GCS.
# Designed to run ONLY on local backup servers (Ubuntu), never on the primary Cloud VM.

GCS_BUCKET="${GCS_BUCKET:-pwujczyk-pt-db-backup}"
GCS_OBJECT="${GCS_OBJECT:-ptfitness-workouts.sql.gz}"
DB_NAME="${DB_NAME:-ptfitness-workouts}"
SERVICE_NAME="${SERVICE_NAME:-fitness-workouts-api}"
RESTORE_DIR="${RESTORE_DIR:-/opt/fitness-db-restore}"
VENV_PYTHON="${RESTORE_DIR}/.venv/bin/python3"
DOWNLOADER="${RESTORE_DIR}/download-gcs-backup.py"
KEY_FILENAME="PT-pwujczyk-pt-db-backup-reader.json"

resolve_key_file() {
  if [[ -n "${GCP_KEY_FILE:-}" && -f "${GCP_KEY_FILE}" ]]; then
    echo "${GCP_KEY_FILE}"
    return 0
  fi

  local candidates=(
    "/etc/fitness-backup/${KEY_FILENAME}"
    /home/*/github/Home.Configuration/"${KEY_FILENAME}"
    /home/*/Home.Configuration/"${KEY_FILENAME}"
    /home/*/repos/Home.Configuration/"${KEY_FILENAME}"
  )

  for candidate in "${candidates[@]}"; do
    if [[ -f "${candidate}" ]]; then
      echo "${candidate}"
      return 0
    fi
  done

  return 1
}

KEY_FILE="$(resolve_key_file || true)"
if [[ -z "${KEY_FILE}" ]]; then
  echo "ERROR: Could not find ${KEY_FILENAME}." >&2
  echo "Place it in /etc/fitness-backup/${KEY_FILENAME} or pull Home.Configuration." >&2
  exit 1
fi

if [[ ! -x "${VENV_PYTHON}" ]]; then
  echo "ERROR: Python venv not found at ${VENV_PYTHON}" >&2
  exit 1
fi

TMP_DUMP="$(mktemp /tmp/ptfitness-workouts-XXXXXX.sql.gz)"
SERVICE_STOPPED=0

cleanup() {
  rm -f "${TMP_DUMP}" "${TMP_DUMP}.part"
  if [[ "${SERVICE_STOPPED}" -eq 1 ]]; then
    echo "Starting ${SERVICE_NAME}..."
    systemctl start "${SERVICE_NAME}" || true
  fi
}
trap cleanup EXIT

echo "[$(date -Iseconds)] Starting DB restore of '${DB_NAME}' from gs://${GCS_BUCKET}/${GCS_OBJECT}"
echo "Using service account key: ${KEY_FILE}"

"${VENV_PYTHON}" "${DOWNLOADER}" "${KEY_FILE}" "${GCS_BUCKET}" "${GCS_OBJECT}" "${TMP_DUMP}"

if [[ ! -s "${TMP_DUMP}" ]]; then
  echo "ERROR: Downloaded dump file is empty. Aborting restore." >&2
  exit 1
fi

echo "Verifying gzip integrity..."
gzip -t "${TMP_DUMP}"

echo "Stopping ${SERVICE_NAME}..."
systemctl stop "${SERVICE_NAME}" || true
SERVICE_STOPPED=1

echo "Recreating local database '${DB_NAME}'..."
sudo -u postgres psql -v ON_ERROR_STOP=1 <<SQL
SELECT pg_terminate_backend(pid)
FROM pg_stat_activity
WHERE datname = '${DB_NAME}' AND pid <> pg_backend_pid();
DROP DATABASE IF EXISTS "${DB_NAME}";
CREATE DATABASE "${DB_NAME}";
SQL

echo "Restoring SQL dump into '${DB_NAME}'..."
# Cloud SQL exports may contain cloudsqlsuperuser/cloudsqladmin ownership lines
# that do not exist on local PostgreSQL, so we ignore non-fatal role errors.
gunzip -c "${TMP_DUMP}" | sudo -u postgres psql -d "${DB_NAME}" -v ON_ERROR_STOP=0 >/dev/null

WORKOUT_COUNT="$(sudo -u postgres psql -d "${DB_NAME}" -tAc "SELECT COUNT(*) FROM workout;" 2>/dev/null || echo "unknown")"
echo "Restore complete. Workouts in '${DB_NAME}': ${WORKOUT_COUNT}"

echo "Starting ${SERVICE_NAME}..."
systemctl start "${SERVICE_NAME}"
SERVICE_STOPPED=0

echo "[$(date -Iseconds)] Restore finished successfully."
