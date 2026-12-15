#!/usr/bin/env bash
#
# keylocker-client-cert.sh
#
# Writes the DigiCert KeyLocker client certificate from SM_CLIENT_CERT_FILE_B64
# to the runner's temp folder and points SM_CLIENT_CERT_FILE at it for the
# rest of the job. Fails with the names of the SM_* secrets that are missing,
# so a repository without access to them fails here and not deep in a build.

set -euo pipefail

missing=()
for name in SM_HOST SM_API_KEY SM_CLIENT_CERT_FILE_B64 SM_CLIENT_CERT_PASSWORD SM_KEYPAIR_ALIAS; do
  if [[ -z ${!name:-} ]]; then missing+=("$name"); fi
done
if ((${#missing[@]} > 0)); then
  echo "::error::These secrets are not available to this job and its environment: ${missing[*]}"
  exit 1
fi

file="$RUNNER_TEMP/keylocker-client.p12"
printf '%s' "$SM_CLIENT_CERT_FILE_B64" | base64 -d >"$file"
echo "SM_CLIENT_CERT_FILE=$file" >>"$GITHUB_ENV"
