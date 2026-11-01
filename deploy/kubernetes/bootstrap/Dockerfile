FROM python:3.12-alpine
USER 10001:0
# The initializer script is supplied read-only by its ConfigMap.
ENTRYPOINT ["python", "/run/config/initialize_hmac.py"]
