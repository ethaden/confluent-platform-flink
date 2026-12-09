FROM node:22.23.4-bookworm-slim

RUN npm install --global --omit=dev @confluentinc/mcp-confluent@1.6.1

USER node
ENTRYPOINT ["mcp-confluent"]
