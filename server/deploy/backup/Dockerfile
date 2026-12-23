FROM postgres:18-alpine
RUN apk add --no-cache age
COPY --chmod=755 backup.sh restore.sh /usr/local/bin/
ENTRYPOINT ["backup.sh"]
