# syntax=docker/dockerfile:1

FROM node:20-alpine AS deps
WORKDIR /app
COPY package.json package-lock.json* ./
RUN npm ci

FROM node:20-alpine AS builder
WORKDIR /app
COPY --from=deps /app/node_modules ./node_modules
COPY . .
# Baked in at build time: NEXT_PUBLIC_* values are inlined into the client bundle, so
# switching the mock for the gateway means rebuilding this image with a new value.
ARG NEXT_PUBLIC_API_BASE=http://localhost:8080
ENV NEXT_PUBLIC_API_BASE=$NEXT_PUBLIC_API_BASE
# Empty means "same host as the API". Set it when the gateway is not in front of the
# RAG service — running Package D alone, that is http://localhost:8000.
ARG NEXT_PUBLIC_ASSISTANT_BASE=
ENV NEXT_PUBLIC_ASSISTANT_BASE=$NEXT_PUBLIC_ASSISTANT_BASE
RUN npm run build

FROM node:20-alpine AS runner
WORKDIR /app
ENV NODE_ENV=production PORT=3000 HOSTNAME=0.0.0.0
RUN addgroup -g 1001 -S nodejs && adduser -S nextjs -u 1001
COPY --from=builder /app/public ./public
COPY --from=builder --chown=nextjs:nodejs /app/.next/standalone ./
COPY --from=builder --chown=nextjs:nodejs /app/.next/static ./.next/static
USER nextjs
EXPOSE 3000
# 127.0.0.1, not localhost: busybox resolves localhost to ::1 first and the Next
# standalone server binds IPv4 only, so the check fails forever on "connection refused"
# while the app is perfectly healthy — and anything waiting on service_healthy hangs.
HEALTHCHECK --interval=10s --timeout=5s --start-period=20s --retries=6 \
  CMD wget -qO- http://127.0.0.1:3000/login > /dev/null || exit 1
CMD ["node", "server.js"]
