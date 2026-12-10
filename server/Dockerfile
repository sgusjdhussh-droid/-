# ─────────────────────────────────────────────────────────────────────────────
# Hamama API — Dockerfile.
#
# An alternative to render.yaml for any container host (Fly.io, Koyeb, Railway,
# a VPS). Multi-stage so the runtime image carries no TypeScript toolchain and
# no dev dependencies: smaller image, smaller attack surface.
# ─────────────────────────────────────────────────────────────────────────────
FROM node:22-alpine AS build
WORKDIR /app
COPY package*.json ./
RUN npm ci --no-audit --no-fund
COPY tsconfig.json ./
COPY src ./src
RUN npm run build

FROM node:22-alpine AS runtime
WORKDIR /app
ENV NODE_ENV=production
COPY package*.json ./
RUN npm ci --omit=dev --no-audit --no-fund && npm cache clean --force
COPY --from=build /app/dist ./dist

# Run unprivileged. The `node` user ships with the official image.
USER node
EXPOSE 8787

# The healthcheck is /health, which now returns 503 when Postgres is down, so
# the orchestrator restarts a container that is up but useless.
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
  CMD node -e "fetch('http://127.0.0.1:8787/health').then(r=>process.exit(r.ok?0:1)).catch(()=>process.exit(1))"

CMD ["node", "dist/index.js"]
