FROM node:20-alpine AS runtime

# node:20-alpine ships with a default 'node' user at uid 1000; remove it before
# adding 'runner' so we keep the sandbox-runner contract of uid 1000.
RUN deluser node \
    && adduser -D -u 1000 -s /sbin/nologin runner \
    && mkdir -p /sandbox \
    && chown runner:runner /sandbox

USER runner:runner
WORKDIR /sandbox

ENV NODE_ENV=production \
    NODE_OPTIONS=--max-old-space-size=224

CMD ["node", "/sandbox/solution.js"]
