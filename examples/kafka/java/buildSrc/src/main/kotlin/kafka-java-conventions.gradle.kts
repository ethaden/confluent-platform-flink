plugins {
    id("java-common-conventions")
}

dependencies {
    implementation("org.apache.kafka:kafka-clients:8.4.1-ce")
    implementation("io.confluent:kafka-streams-avro-serde:8.4.1")
}
