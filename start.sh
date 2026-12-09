#!/bin/bash
set -e

# Configuration
ENABLE_OLLAMA=false
# Mistral requires lots of memory, at least 8GB for the pod to run properly.
#OLLAMA_MODEL="mistral:latest"
# As alternative, use qwen3.5:2b
OLLAMA_MODEL="qwen3.5:2b"
OLLAMA_NAMESPACE="ollama"

# Parse command line arguments
while [[ $# -gt 0 ]]; do
  case $1 in
    --enable-ollama)
      ENABLE_OLLAMA=true
      shift
      ;;
    --ollama-model)
      OLLAMA_MODEL="$2"
      shift 2
      ;;
    *)
      echo "Unknown option: $1"
      echo "Usage: $0 [OPTIONS]"
      echo "  --enable-ollama       Enable Ollama deployment in Kubernetes"
      echo "  --ollama-model MODEL  Ollama model to use (default: qwen3.5:2b)"
      exit 1
      ;;
  esac
done

# Create a kubernetes cluster in Docker (using standard registries directly from the internet)
kind create cluster --config=kubernetes/kind-cluster.yaml || exit 1
# Alternatively, use an image mirror instead (e.g. if governance policies block you from using the internet directly).
# Comment the previous `kind create ...` line and uncomment the line `kind create cluster --config=kubernetes/kind-cluster-with-local-image-registry.yaml` below.
# Then you need to update two things: First, the `kind` command must pull its base image from the mirror.
# This is done by explicitly stating the image with full path on the command line (see below `kind create cluster ...`).
# Second, `kind` uses the internal service `containerd` for fetching images, by default directly from the internet.
# We need to configure containerd to use the mirror instead. 
# Make sure to customize `hosts.toml` files in `custom-registry/certs.d according to your setup
# Each subfolder contains the settings for a specific container image domain (i.e. docker.io, quay.io and k8s.io).
# In our example, we set up a mirror in the `custom-registry/docker-nexus-proxy` folder 
# and make three separate repository mirrors available inside of docker,
# One for each of the registries mentioned above.
# These `hosts.toml` file configure the internal containerd instance which is included in `kind` such that all requests to the specified registries
# are sent to the configured local mirrors instead. You need one mirror for each registry, i.e. docker.io, quay.io and k8s.io.
# You can configure each of them to listen on a unique port.
# TODO: Please uncomment both the `export KIND_MIRROR_IMAGE`and `kind create` lines below.
# Update the URL to point to your real container image mirror for docker.io.
# NOTE: The base images used by kind (e.g. coredns) are included in kind directly. They are NOT pulled from the internet.
# NOTE: In the next line we assume our image mirror (e.g. nexus) is listening for requests for images from docker.io on the Docker host, Port 15001
#export KIND_MIRROR_IMAGE=${EXPOSED_HOST}:15001/kindest/node:v1.37.0
#kind create cluster --config=kubernetes/kind-cluster-with-local-image-registry.yaml --image $KIND_MIRROR_IMAGE || exit 1

if [[ "${REMOTE_CONTAINERS:-}" == "true" ]]; then
  KIND_KUBECONFIG_CLUSTER=$(kubectl config view --minify -o jsonpath='{.clusters[0].name}') || exit 1
  KIND_API_SERVER=$(kubectl config view --minify -o jsonpath='{.clusters[0].cluster.server}') || exit 1
  KIND_TLS_SERVER_NAME="${KIND_API_SERVER#https://}"
  KIND_TLS_SERVER_NAME="${KIND_TLS_SERVER_NAME%:*}"
  kubectl config set-cluster "$KIND_KUBECONFIG_CLUSTER" \
    --server="https://docker.internal:${KIND_API_SERVER##*:}" \
    --tls-server-name="$KIND_TLS_SERVER_NAME" || exit 1
fi

# Install nginx as ingress controller
#kubectl apply -f https://kind.sigs.k8s.io/examples/ingress/deploy-ingress-nginx.yaml
#helm install my-release oci://ghcr.io/nginxinc/charts/nginx-ingress --version 2.0.0

# Initialize helm repos
helm repo add traefik https://traefik.github.io/charts
helm repo add rustfs https://rustfs.github.io/helm/
helm repo add confluentinc https://packages.confluent.io/helm
helm repo add jetstack https://charts.jetstack.io --force-update
helm repo update

# Pin Helm chart versions to the latest stable releases.
export HELM_VERSION_FLAG_TRAEFIK="--version 43.1.0"
export HELM_VERSION_FLAG_RUSTFS="--version 1.0.7"
export HELM_VERSION_FLAG_CERTMANAGER="--version v1.21.3"
export HELM_VERSION_FLAG_CONFLUENT_FOR_KUBERNETES="--version 0.2038.24"
export HELM_VERSION_FLAG_CONFLUENT_MANAGER_FOR_FLINK="--version 2.5.1"
export HELM_VERSION_FLAG_FLINK_OPERATOR="--version 1.161.2"
# Used when running the RustFS "rc" command line tool
export RUSTFS_VERSION="v0.1.38"
export AWS_ACCESS_KEY_ID="admin"
export AWS_SECRET_ACCESS_KEY="rustfs-secret-key"
export AWS_DEFAULT_REGION="us-east-1"
export AWS_ACCESS_KEY_ID_CMF="cmf-rustfs-key"
export AWS_SECRET_ACCESS_KEY_CMF="cmf-rustfs-secret"

# Export Ollama configuration
export ENABLE_OLLAMA="$ENABLE_OLLAMA"
export OLLAMA_MODEL="$OLLAMA_MODEL"
export OLLAMA_NAMESPACE="$OLLAMA_NAMESPACE"
export OLLAMA_ENDPOINT="http://ollama.${OLLAMA_NAMESPACE}.svc.cluster.local:11434"

poll_endpoint() {
    local url="${1:?Error: URL endpoint is required}"
    local max_attempts="${2:-200}"
    local sleep_seconds="${3:-2}"
    local attempt=1
    echo "Wait until $url is reachable (max $max_attempts attempts, $sleep_seconds seconds between attempts)..."

    while [ "$attempt" -le "$max_attempts" ]; do
        local status
        status=$(curl -s -o /dev/null -w "%{http_code}" "$url")

        echo "Trying to reach $url: attempt $attempt: HTTP $status"

        if [ "$status" -ne 503 ] && [ "$status" -ne 404 ] && [ "$status" -ne 000 ]; then
            echo "Finished! Endpoint $url is stable with HTTP $status."
            return 0
        fi

        sleep "$sleep_seconds"
        ((attempt++))
    done

    echo "Timeout: Endpoint failed to stabilize."
    return 1
}

# Alternative: Install traefik as ingress controller with Loadbalancer
helm upgrade -n traefik --create-namespace --install traefik traefik/traefik $HELM_VERSION_FLAG_TRAEFIK -f kubernetes/helm-traefik.yaml

# Install RustFS as minio is not maintained anymore
helm upgrade -n rustfs --create-namespace --install rustfs rustfs/rustfs $HELM_VERSION_FLAG_RUSTFS -f kubernetes/helm-rustfs.yaml
#kubectl create namespace rustfs-flink
#kubectl -n rustfs-flink apply -f kubernetes/k8s-rustfs-flink-tenant.yaml
# Wait until RustFS is ready
poll_endpoint http://rustfs/ || exit 1
# Create a new bucket "cmf-bucket" in RustFS for CMF, with access key "cmf-rustfs-key" and secret "cmf-rustfs-secret"
envsubst < kubernetes/k8s-rustfs-create-cmf-bucket.yaml | kubectl apply -f -

#helm upgrade -n minio-operator --create-namespace --install minio-operator minio-operator/operator -f kubernetes/k8s-minio-operator.yaml
# Install a minio tenant for flink
#helm upgrade -n minio-flink --create-namespace --install  minio-flink minio-operator/tenant -f kubernetes/k8s-minio-flink.yaml

# Create a namespace called "confluent" and switch to it
kubectl create namespace confluent
kubectl config set-context --current --namespace confluent

# Configure bearer access to the Confluent Platform Metadata Service with username "kafka", password "kafka":
kubectl create secret generic c3-mds-client \
  --from-file=bearer.txt=confluent/platform/mds-credentials.txt \
  --namespace confluent

# Install the operator of Confluent for Kubernetes

helm upgrade --install confluent-operator confluentinc/confluent-for-kubernetes \
  $HELM_VERSION_FLAG_CONFLUENT_FOR_KUBERNETES -f kubernetes/helm-confluent-for-kubernetes.yaml
# Install a CP cluster: Please check versions of images used by the custom resources in the yaml file
kubectl apply -f confluent/platform/confluent-platform.yaml

# Install cert-manager
helm upgrade --install \
  cert-manager jetstack/cert-manager \
  --namespace cert-manager \
  --create-namespace \
  $HELM_VERSION_FLAG_CERTMANAGER \
  --set crds.enabled=true

# Install the Confluent Platform for Apache Flink Kubernetes operator
kubectl create namespace flink
helm upgrade -n flink-operator --create-namespace --install cp-flink-kubernetes-operator \
confluentinc/flink-kubernetes-operator $HELM_VERSION_FLAG_FLINK_OPERATOR -f kubernetes/k8s-flink-kubernetes-operator.yaml

# Deploy Ollama if enabled (before CMF installation so it's ready for SQL assistance)
if [ "$ENABLE_OLLAMA" = true ]; then
  echo "Deploying Ollama in namespace $OLLAMA_NAMESPACE..."
  kubectl create namespace "$OLLAMA_NAMESPACE" || true

  # Create Ollama deployment from external YAML file
  envsubst '${OLLAMA_NAMESPACE}' < kubernetes/k8s-ollama-deployment.yaml | kubectl apply -f -

  # Wait for Ollama to be ready
  echo "Waiting for Ollama to be ready..."
  kubectl rollout status deployment/ollama -n "$OLLAMA_NAMESPACE" --timeout=5m

  # Pull the specified model
  echo "Pulling Ollama model: $OLLAMA_MODEL"
  kubectl exec -n "$OLLAMA_NAMESPACE" deployment/ollama -- ollama pull "$OLLAMA_MODEL"

  echo "Ollama deployed successfully at endpoint: $OLLAMA_ENDPOINT"
fi

# Install Confluent Manager for Apache Flink
envsubst '${AWS_ACCESS_KEY_ID_CMF} ${AWS_SECRET_ACCESS_KEY_CMF} ${ENABLE_OLLAMA} ${OLLAMA_MODEL} ${OLLAMA_ENDPOINT}' \
  < kubernetes/helm-confluent-manager-for-apache-flink.yaml | \
helm upgrade --create-namespace --install cmf \
confluentinc/confluent-manager-for-apache-flink $HELM_VERSION_FLAG_CONFLUENT_MANAGER_FOR_FLINK \
--namespace flink -f -

# Create a service account for managing flink resources
#kubectl -n flink create serviceaccount flink-service-account
#kubectl create clusterrolebinding flink-role-binding-flink --clusterrole=edit --serviceaccount=default:flink-service-account

kubectl -n flink apply -f kubernetes/k8s-flink-ingress.yaml

kubectl create namespace flink-my-environment
kubectl apply -f kubernetes/k8s-flink-application-rbac.yaml || exit 1
kubectl -n flink-my-environment create secret generic rustfs-s3-credentials \
  --from-literal=access-key="$AWS_ACCESS_KEY_ID_CMF" \
  --from-literal=secret-key="$AWS_SECRET_ACCESS_KEY_CMF" || exit 1
# We need to wait until Flink is available...
CMF_URL="http://flink/cmf/api/v1/environments"

poll_endpoint $CMF_URL || exit 1
# Create a catalog (Schema Registry)
curl -H "Content-Type: application/json" \
  -X POST http://flink/cmf/api/v1/catalogs/kafka \
  -d@kubernetes/rest-flink-my-catalog.json
# Create an environment
curl -H "Content-Type: application/json" \
  -X POST http://flink/cmf/api/v1/environments \
  -d@kubernetes/rest-flink-my-environment.json
# Create a compute pool
curl -v -H "Content-Type: application/json" \
-X POST http://flink/cmf/api/v1/environments/myenv/compute-pools \
-d@kubernetes/rest-flink-my-compute-pool.json
# Create a database (the Kafka cluster)
curl -H "Content-Type: application/json" \
  -X POST http://flink/cmf/api/v1/catalogs/kafka/mycatalog/databases \
  -d@kubernetes/rest-flink-my-database.json


# Calculate expiration time
#END_TIME=$((SECONDS + TIMEOUT_SECS))

#echo "Polling $URL for up to ${TIMEOUT_SECS}s..."

# For deleting resources (we are NOT actually running these here. They are just provided for convenience)
if [ 1 -eq 0 ]; then
  curl -H "Content-Type: application/json" -X DELETE http://flink/cmf/api/v1/catalogs/kafka/mycatalog/databases/mykafka
  curl -H "Content-Type: application/json" -X DELETE http://flink/cmf/api/v1/environments/myenv/compute-pools/mypool
  curl -H "Content-Type: application/json" -X DELETE http://flink/cmf/api/v1/environments/myenv
  curl -H "Content-Type: application/json" -X DELETE http://flink/cmf/api/v1/catalogs/kafka/mycatalog
fi

# Create the orders input and statistics output topics, and the datagen connector
kubectl apply -f kubernetes/k8s-connector-datagen-orders.yaml

# Deploy the Confluent MCP server and AnythingLLM when Ollama is enabled
if [ "$ENABLE_OLLAMA" = true ]; then
  ANYTHINGLLM_NAMESPACE="anythingllm"
  kubectl create namespace "$ANYTHINGLLM_NAMESPACE" --dry-run=client -o yaml | kubectl apply -f -

  docker build \
    --file kubernetes/mcp-confluent.Dockerfile \
    --tag mcp-confluent:1.6.1 .
  kind load docker-image mcp-confluent:1.6.1
  kubectl apply -f kubernetes/k8s-mcp-confluent.yaml
  kubectl rollout status deployment/mcp-confluent -n "$ANYTHINGLLM_NAMESPACE" --timeout=5m

  if ! kubectl get secret anythingllm-auth -n "$ANYTHINGLLM_NAMESPACE" >/dev/null 2>&1; then
    kubectl create secret generic anythingllm-auth \
      --namespace "$ANYTHINGLLM_NAMESPACE" \
      --from-literal=JWT_SECRET="$(openssl rand -hex 32)"
  fi

  envsubst '${OLLAMA_MODEL}' < kubernetes/k8s-anythingllm.yaml | kubectl apply -f -
  kubectl rollout status deployment/anythingllm -n "$ANYTHINGLLM_NAMESPACE" --timeout=5m
  echo "AnythingLLM is available at http://anythingllm and https://anythingllm"
fi

