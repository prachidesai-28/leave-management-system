#!/usr/bin/env bash
# Starts the Spring Boot backend (port 8080, internal) and Nginx (public $PORT) in one container.
set -euo pipefail

# Accept a standard connection string (postgresql://user:password@host/db?sslmode=require),
# as given by Neon, Render or Supabase, and turn it into the JDBC settings the backend reads.
if [ -n "${DATABASE_URL:-}" ] && [ -z "${DB_URL:-}" ]; then
  rest="${DATABASE_URL#*://}"
  creds="${rest%%@*}"
  hostdb="${rest#*@}"
  sslmode="$(printf '%s' "$hostdb" | grep -o 'sslmode=[a-z-]*' || true)"
  hostdb="${hostdb%%\?*}"
  export DB_USERNAME="${creds%%:*}"
  export DB_PASSWORD="${creds#*:}"
  export DB_URL="jdbc:postgresql://${hostdb}${sslmode:+?$sslmode}"
fi

# Public address: Render sets RENDER_EXTERNAL_URL automatically.
export PUBLIC_URL="${PUBLIC_URL:-${RENDER_EXTERNAL_URL:-http://localhost:${PORT}}}"
export ALLOWED_ORIGINS="${ALLOWED_ORIGINS:-$PUBLIC_URL}"

envsubst '${PORT}' < /app/nginx.conf.template > /etc/nginx/conf.d/app.conf

java -Dserver.port=8080 -jar /app/app.jar &
nginx -g 'daemon off;' &

# Stop the container if either process exits, so the platform restarts it.
wait -n
exit $?
