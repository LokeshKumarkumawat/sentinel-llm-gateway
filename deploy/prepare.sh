#!/usr/bin/env bash
# Copies files from infra/ into the chart, so there is only one original of each. Run it before every helm command.
set -euo pipefail
cd "$(dirname "$0")/.."
files=deploy/helm/sentinel/files
rm -rf "$files"
mkdir -p "$files"/{postgres,prometheus,grafana,dashboards,wiremock}
cp infra/postgres/*.sh "$files/postgres/"
cp infra/prometheus/rules.yml "$files/prometheus/"
cp infra/grafana/provisioning/*/*.yml "$files/grafana/"
cp infra/grafana/dashboards/*.json "$files/dashboards/"
cp -r infra/wiremock/mappings infra/wiremock/__files "$files/wiremock/"
