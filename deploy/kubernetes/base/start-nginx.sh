#!/bin/sh
set -eu
cluster_dns=$(awk '/^nameserver / {print $2; exit}' /etc/resolv.conf)
case "$cluster_dns" in *[!0-9.]*|'') echo 'IPv4 cluster DNS required' >&2; exit 1;; esac
sed "s/__CLUSTER_DNS__/$cluster_dns/g" /run/config/nginx.conf > /tmp/nginx.conf
exec nginx -c /tmp/nginx.conf -g 'daemon off;'
