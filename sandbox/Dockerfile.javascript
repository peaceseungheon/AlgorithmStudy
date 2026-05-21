FROM node:20-alpine AS runtime

RUN adduser -D -u 1000 -s /sbin/nologin runner \
    && mkdir -p /sandbox \
    && chown runner:runner /sandbox

USER runner:runner
WORKDIR /sandbox

ENV NODE_ENV=production \
    NODE_OPTIONS=--max-old-space-size=224

CMD ["node", "/sandbox/solution.js"]
