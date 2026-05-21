FROM eclipse-temurin:21-jdk-alpine AS runtime

RUN adduser -D -u 1000 -s /sbin/nologin runner \
    && mkdir -p /sandbox \
    && chown runner:runner /sandbox

USER runner:runner
WORKDIR /sandbox

# JIT 비활성으로 짧은 실행 오버헤드 축소 + 메모리 절약
ENV JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -Xshare:auto -XX:TieredStopAtLevel=1"

CMD ["sh", "-c", "javac -d /sandbox /sandbox/Solution.java && java -cp /sandbox Solution"]
