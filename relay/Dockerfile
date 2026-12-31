# For Dokku and other container hosts. Holds only the launcher: it downloads the relay and keeps it up to date in /data.
FROM node:24-alpine
WORKDIR /app
COPY launcher.js .
ENV RELAY_HOME=/data
# Not created here on purpose: without storage mounted at /data the relay fails to start instead of losing its keys later.
USER node
CMD ["node", "launcher.js"]
