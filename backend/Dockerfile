# Dockerfile — Bóveda backend
# Node 22 trae el modulo nativo node:sqlite (flag --experimental-sqlite).
FROM node:22-slim

WORKDIR /app

# Producción: activa el guard de arranque (aborta si faltan JWT_SECRET / MASTER_KEY)
# y hace que npm omita devDependencies.
ENV NODE_ENV=production

# Instalar dependencias (express + nodemailer).
COPY package.json package-lock.json ./
RUN npm ci --omit=dev

# Copiar el codigo y el cliente web (public/ se sirve como estático en /).
COPY src ./src
COPY public ./public

# Los datos persistentes (DB + blobs cifrados) viven en /data (volumen montado).
ENV DB_PATH=/data/app.db
ENV BLOB_DIR=/data/blobs
ENV PORT=3000
RUN mkdir -p /data

EXPOSE 3000

# MASTER_KEY se inyecta como secreto en el entorno (NUNCA en la imagen).
CMD ["node", "--experimental-sqlite", "src/server.js"]
