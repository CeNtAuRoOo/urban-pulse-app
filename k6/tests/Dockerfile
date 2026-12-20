# El propio test de proceso sirve las respuestas en loopback con la red exterior deshabilitada.
FROM node:24-alpine
COPY --from=grafana/k6:1.4.2@sha256:3656673de3f30424e8ebcfa46acd9558d83b6a43612d0f668ffeac953950c6c7 /usr/bin/k6 /usr/bin/k6
WORKDIR /app
USER node
CMD ["node", "--test", "k6/tests/binary.test.mjs"]
