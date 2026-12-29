FROM node:22-bookworm-slim
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --omit=dev --ignore-scripts && npm cache clean --force
COPY src/relay.mjs src/protocol.mjs src/accounts.mjs src/phone-recovery.mjs src/contacts.mjs src/connection-diagnostics.mjs src/version.mjs ./src/
COPY config/contact-defaults.json ./config/
USER node
EXPOSE 8443
CMD ["node", "src/relay.mjs"]
