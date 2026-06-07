"""
Sidecar container — scrapes Prometheus metrics from the Spring Boot service
and pushes them to Grafana's OTLP-compatible remote-write endpoint with the
X-Scope-OrgID: tenant2 header so they land in the correct Grafana tenant.

This mirrors the real-world sidecar pattern used to route metrics to a
specific Grafana Cloud tenant (Tenant 2 = team org, not default).
"""

import os
import time
import requests
import logging
from prometheus_client.parser import text_string_to_metric_families

logging.basicConfig(level=logging.INFO, format="%(asctime)s [sidecar] %(message)s")
logger = logging.getLogger(__name__)

# --- Configuration via env vars (set in docker-compose / k8s manifests) ---
# Where the Spring Boot /actuator/prometheus endpoint lives
SOURCE_URL = os.getenv("METRICS_SOURCE_URL", "http://localhost:8080/actuator/prometheus")

# Grafana Mimir remote-write endpoint (Mimir is Grafana's metrics backend)
REMOTE_WRITE_URL = os.getenv(
    "REMOTE_WRITE_URL",
    "http://grafana:3000/api/v1/push"
)

# Tenant header — routes metrics to Grafana Org 2 ("Team Org")
TENANT_ID = os.getenv("TENANT_ID", "tenant2")

# How often to scrape & push (seconds)
PUSH_INTERVAL = int(os.getenv("PUSH_INTERVAL", "15"))

# Grafana service account / admin credentials for pushing
GRAFANA_USER = os.getenv("GRAFANA_USER", "admin")
GRAFANA_PASSWORD = os.getenv("GRAFANA_PASSWORD", "admin")


def scrape_metrics(url: str) -> str:
    """Fetch raw Prometheus text from the Spring Boot actuator endpoint."""
    resp = requests.get(url, timeout=10)
    resp.raise_for_status()
    return resp.text


def parse_and_push(raw_metrics: str):
    """
    Parse Prometheus exposition format and push each metric family
    to Grafana's Prometheus remote-write compatible API.

    In a production setup you'd use the actual Prometheus remote-write
    protobuf format. For this local learning project, we use Grafana's
    built-in Prometheus API to write metrics via the /api/v1/import/prometheus
    endpoint which accepts Prometheus text format directly.
    """
    headers = {
        "Content-Type": "text/plain",
        "X-Scope-OrgID": TENANT_ID,
    }

    # Filter to only our app metrics (logpulse_*) to avoid noise
    filtered_lines = []
    for line in raw_metrics.splitlines():
        if line.startswith("logpulse_") or line.startswith("# HELP logpulse") or line.startswith("# TYPE logpulse"):
            filtered_lines.append(line)

    if not filtered_lines:
        logger.debug("No logpulse metrics found yet — skipping push")
        return

    payload = "\n".join(filtered_lines) + "\n"

    try:
        resp = requests.post(
            REMOTE_WRITE_URL,
            data=payload,
            headers=headers,
            auth=(GRAFANA_USER, GRAFANA_PASSWORD),
            timeout=10,
        )
        if resp.status_code < 300:
            logger.info(
                "Pushed %d metric lines to %s (tenant=%s) — HTTP %d",
                len(filtered_lines), REMOTE_WRITE_URL, TENANT_ID, resp.status_code,
            )
        else:
            logger.warning("Push returned HTTP %d: %s", resp.status_code, resp.text[:200])
    except requests.RequestException as e:
        logger.error("Failed to push metrics: %s", e)


def main():
    logger.info("Sidecar starting — source=%s, target=%s, tenant=%s, interval=%ds",
                SOURCE_URL, REMOTE_WRITE_URL, TENANT_ID, PUSH_INTERVAL)

    while True:
        try:
            raw = scrape_metrics(SOURCE_URL)
            parse_and_push(raw)
        except requests.RequestException as e:
            logger.warning("Scrape failed (service may not be ready): %s", e)
        except Exception as e:
            logger.error("Unexpected error: %s", e, exc_info=True)

        time.sleep(PUSH_INTERVAL)


if __name__ == "__main__":
    main()
