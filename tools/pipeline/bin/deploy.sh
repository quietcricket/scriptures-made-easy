#!/usr/bin/env bash
# Publish the content bundle to the EC2 host.
#
# Required environment:
#   FOJING_DEPLOY_HOST   ssh target, e.g. ubuntu@fojing.example.com
#   FOJING_DEPLOY_PATH   document root on the host, e.g. /var/www/fojing
#
# The host must serve that directory over HTTPS. Android blocks cleartext
# HTTP by default, so a plain http:// origin will fail at runtime.
set -euo pipefail

: "${FOJING_DEPLOY_HOST:?set FOJING_DEPLOY_HOST}"
: "${FOJING_DEPLOY_PATH:?set FOJING_DEPLOY_PATH}"

DIST="$(cd "$(dirname "$0")/.." && pwd)/dist"
[ -d "$DIST" ] || { echo "no dist/ — run 'npm run publish' first" >&2; exit 1; }

rsync -avz --delete "$DIST/" "$FOJING_DEPLOY_HOST:$FOJING_DEPLOY_PATH/"
echo "deployed to $FOJING_DEPLOY_HOST:$FOJING_DEPLOY_PATH"
