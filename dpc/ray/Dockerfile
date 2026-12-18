FROM python:3.11-slim

WORKDIR /app

RUN pip install --no-cache-dir "ray[default]==2.48.0"

COPY gateway.py .

ENV PYTHONUNBUFFERED=1

EXPOSE 8090
