# syntax=docker/dockerfile:1
# Build: docker build -t triage/frontend:local frontend     Tests: docker build --target test frontend

FROM node:22.12.0-alpine AS deps
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund

FROM deps AS source
COPY index.html tsconfig.json vite.config.ts ./
COPY src src

FROM source AS test
RUN npm test

FROM source AS build
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.27.3-alpine
# Where /bff is proxied to; substituted into the template at start-up.
ENV BFF_UPSTREAM=http://bff:8086
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist /usr/share/nginx/html
LABEL org.opencontainers.image.title="frontend" \
      org.opencontainers.image.description="Pipeline Failure Triage Platform: frontend" \
      org.opencontainers.image.vendor="pipeline-triage"
# Numeric uid of the nginx user of the base image.
USER 101:101
# Port 8087. Runs with a read-only root file system (writable: /tmp, /etc/nginx/conf.d, /var/cache/nginx).
EXPOSE 8087
HEALTHCHECK --interval=10s --timeout=5s --start-period=10s --retries=6 \
    CMD wget -q -O /dev/null http://127.0.0.1:8087/healthz || exit 1
