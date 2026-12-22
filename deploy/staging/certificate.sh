#!/usr/bin/env bash
# HTTPS 인증서를 발급하거나, 만료가 가까우면 갱신한다. 서버에서 root로 실행한다.
set -euo pipefail

set -a
# shellcheck disable=SC1091
. /opt/trade101/server.env
set +a

web=$(docker ps -q --filter label=com.docker.compose.project=trade101-staging --filter label=com.docker.compose.service=web)
if [[ -n $web ]]; then
  method=(--webroot -w /var/www/certbot) ports=()
else
  # 인증서가 없으면 Nginx가 뜨지 못하므로 첫 발급은 certbot이 80번 포트를 직접 연다.
  method=(--standalone) ports=(-p 80:80)
fi

docker run --rm "${ports[@]}" -v /etc/letsencrypt:/etc/letsencrypt -v /var/www/certbot:/var/www/certbot \
  certbot/certbot:v5.12.1@sha256:413b8d8eecba42541b89c2e0fa9bcc858ac110447371a7f4fd79b789283344dc \
  certonly --non-interactive --agree-tos --register-unsafely-without-email --keep-until-expiring \
  -d "$TRADE101_HOST" "${method[@]}"

if [[ -n $web ]]; then
  docker exec "$web" nginx -s reload
fi
