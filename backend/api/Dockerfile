FROM eclipse-temurin:23-jre-noble
ENV TZ=Asia/Shanghai
WORKDIR /srv/joker
# 逻辑备份使用 MySQL 官方数据格式，工具运行时只使用当前业务库账号。
RUN apt-get update && apt-get install -y --no-install-recommends mysql-client tzdata \
    && rm -rf /var/lib/apt/lists/* \
    && install -d -o 10001 -g 10001 -m 0700 /srv/ops-backups \
    && install -d -o 10001 -g 10001 /srv/uploads
COPY target/joker-api.jar ./joker-api.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-Duser.timezone=Asia/Shanghai", "-jar", "/srv/joker/joker-api.jar"]
