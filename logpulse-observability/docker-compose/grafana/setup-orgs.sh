#!/bin/sh
# Wait for Grafana to be ready, then create Org 2 ("Team Org" / tenant2)
# and add a Prometheus datasource to it.
# Grafana auto-creates Org 1 ("Main Org") on first boot.

set -e

GRAFANA_URL="http://grafana:3000"
GRAFANA_USER="admin"
GRAFANA_PASS="admin"

echo "Waiting for Grafana to start..."
until curl -sf "${GRAFANA_URL}/api/health" > /dev/null 2>&1; do
  sleep 2
done
echo "Grafana is up!"

# Create Org 2 (idempotent — will 409 if it already exists)
echo "Creating Team Org (tenant2)..."
HTTP_CODE=$(curl -s -o /dev/null -w "%{http_code}" \
  -X POST "${GRAFANA_URL}/api/orgs" \
  -H "Content-Type: application/json" \
  -u "${GRAFANA_USER}:${GRAFANA_PASS}" \
  -d '{"name": "Team Org"}')

if [ "$HTTP_CODE" = "200" ]; then
  echo "Team Org created (Org ID 2)"
elif [ "$HTTP_CODE" = "409" ]; then
  echo "Team Org already exists"
else
  echo "Unexpected response creating org: HTTP ${HTTP_CODE}"
fi

# Add admin user to Org 2 so they can switch to it in the Grafana UI
echo "Adding admin to Team Org..."
curl -s -X POST "${GRAFANA_URL}/api/orgs/2/users" \
  -H "Content-Type: application/json" \
  -u "${GRAFANA_USER}:${GRAFANA_PASS}" \
  -d '{"loginOrEmail": "admin", "role": "Admin"}' || true

# Switch admin context to Org 2 to create datasource there
echo "Switching admin to Org 2..."
curl -s -X POST "${GRAFANA_URL}/api/user/using/2" \
  -u "${GRAFANA_USER}:${GRAFANA_PASS}" || true

# Create Prometheus datasource in Org 2
echo "Creating Prometheus datasource in Org 2..."
curl -s -X POST "${GRAFANA_URL}/api/datasources" \
  -H "Content-Type: application/json" \
  -u "${GRAFANA_USER}:${GRAFANA_PASS}" \
  -d '{
    "name": "Prometheus",
    "type": "prometheus",
    "access": "proxy",
    "url": "http://prometheus:9090",
    "isDefault": true
  }' || true

# Switch admin back to Org 1
echo "Switching admin back to Org 1..."
curl -s -X POST "${GRAFANA_URL}/api/user/using/1" \
  -u "${GRAFANA_USER}:${GRAFANA_PASS}" || true

echo "Grafana org setup complete!"
