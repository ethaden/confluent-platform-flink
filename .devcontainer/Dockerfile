# Use the current Ubuntu release for the development environment.
FROM ubuntu:latest

ARG CONFLUENT_PLATFORM_VERSION=8.4.1
ARG KIND_VERSION=v0.33.0
ARG KUBECTL_VERSION=v1.37.2
ARG HELM_VERSION=v4.3.1
ARG GRADLE_VERSION=9.9.0
ARG MAVEN_VERSION=3.10.0

ENV DEBIAN_FRONTEND=noninteractive

# Install Docker, Kubernetes, Java, build tools, and Confluent CLIs in one layer.
RUN set -eux; \
    ARCH="$(dpkg --print-architecture)"; \
    install -m 0755 -d /etc/apt/keyrings; \
    apt-get update; \
    apt-get install -y --no-install-recommends \
        apt-transport-https ca-certificates curl gettext-base gnupg git git-extras openssh-client \
        openjdk-25-jdk unzip; \
    curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc; \
    chmod a+r /etc/apt/keyrings/docker.asc; \
    echo "deb [arch=${ARCH} signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "$VERSION_CODENAME") stable" \
        > /etc/apt/sources.list.d/docker.list; \
    apt-get update; \
    apt-get install -y --no-install-recommends docker-ce-cli docker-compose-plugin; \
    curl -fsSL "https://kind.sigs.k8s.io/dl/${KIND_VERSION}/kind-linux-${ARCH}" -o /usr/local/bin/kind; \
    chmod 0755 /usr/local/bin/kind; \
    curl -fsSL "https://dl.k8s.io/release/${KUBECTL_VERSION}/bin/linux/${ARCH}/kubectl" -o /usr/local/bin/kubectl; \
    chmod 0755 /usr/local/bin/kubectl; \
    curl -fsSL "https://get.helm.sh/helm-${HELM_VERSION}-linux-${ARCH}.tar.gz" -o /tmp/helm.tar.gz; \
    tar -xzf /tmp/helm.tar.gz -C /tmp; \
    install -m 0755 "/tmp/linux-${ARCH}/helm" /usr/local/bin/helm; \
    curl -fsSL "https://services.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip" -o /tmp/gradle.zip; \
    unzip -q /tmp/gradle.zip -d /opt; \
    ln -s "/opt/gradle-${GRADLE_VERSION}/bin/gradle" /usr/local/bin/gradle; \
    curl -fsSL "https://dlcdn.apache.org/maven/maven-3/${MAVEN_VERSION}/binaries/apache-maven-${MAVEN_VERSION}-bin.tar.gz" -o /tmp/maven.tar.gz; \
    tar -xzf /tmp/maven.tar.gz -C /opt; \
    ln -s "/opt/apache-maven-${MAVEN_VERSION}/bin/mvn" /usr/local/bin/mvn; \
    mkdir -p /opt/confluent /tmp/confluent-cli; \
    curl -fsSL "https://packages.confluent.io/archive/${CONFLUENT_PLATFORM_VERSION%.*}/confluent-community-${CONFLUENT_PLATFORM_VERSION}.tar.gz" \
        | tar -xz --strip-components=1 -C /opt/confluent; \
    curl -fsSL "https://packages.confluent.io/confluent-cli/archives/latest/confluent_linux_${ARCH}.tar.gz" \
        | tar -xz -C /tmp/confluent-cli; \
    install -m 0755 "$(find /tmp/confluent-cli -type f -name confluent -print -quit)" /usr/local/bin/confluent; \
    apt-get clean; \
    rm -rf /var/lib/apt/lists/* /tmp/helm.tar.gz "/tmp/linux-${ARCH}" /tmp/gradle.zip /tmp/maven.tar.gz /tmp/confluent-cli

ENV CONFLUENT_HOME=/opt/confluent
ENV PATH="/opt/confluent/bin:${PATH}"

# Install uv globally
#COPY --from=ghcr.io/astral-sh/uv:latest /uv /uvx /bin/

WORKDIR /workspaces