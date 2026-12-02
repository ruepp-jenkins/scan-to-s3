FROM node:lts-alpine AS builder

WORKDIR /app

COPY backend/package*.json ./
RUN npm ci --omit=dev

# Browser libraries for reading archives
WORKDIR /vendor
COPY frontend/package*.json ./
RUN npm ci --omit=dev && \
    mkdir -p dist/7z && \
    cp node_modules/@zip.js/zip.js/index.min.js dist/zip.js && \
    cp node_modules/@zip.js/zip.js/LICENSE dist/zip.LICENSE && \
    cp node_modules/7z-wasm/7zz.es6.js node_modules/7z-wasm/7zz.wasm dist/7z/ && \
    cp node_modules/7z-wasm/License.txt node_modules/7z-wasm/unRarLicense.txt dist/7z/

FROM node:lts-alpine

RUN apk upgrade --no-cache && \
    addgroup -g 1001 -S nodejs && \
    adduser -S nodejs -u 1001

WORKDIR /app

COPY --from=builder --chown=nodejs:nodejs /app/node_modules ./node_modules
COPY --chown=nodejs:nodejs backend/package.json ./
COPY --chown=nodejs:nodejs backend/src ./src
COPY --chown=nodejs:nodejs frontend/index.html ./public/
COPY --chown=nodejs:nodejs frontend/css ./public/css
COPY --chown=nodejs:nodejs frontend/js ./public/js
COPY --from=builder --chown=nodejs:nodejs /vendor/dist ./public/vendor

USER nodejs

EXPOSE 3000

HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://localhost:3000/health || exit 1

CMD ["node", "src/index.js"]
