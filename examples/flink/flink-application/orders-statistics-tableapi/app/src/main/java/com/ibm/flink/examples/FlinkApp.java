package com.ibm.flink.examples;

import java.time.Duration;
import java.time.ZoneOffset;

import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.table.api.DataTypes;
import static org.apache.flink.table.api.Expressions.$;
import static org.apache.flink.table.api.Expressions.lit;
import org.apache.flink.table.api.Schema;
import org.apache.flink.table.api.Slide;
import org.apache.flink.table.api.Table;
import org.apache.flink.table.api.TableDescriptor;
import org.apache.flink.table.api.TableEnvironment;
import org.apache.flink.table.api.TablePipeline;
import org.apache.flink.table.api.bridge.java.StreamTableEnvironment;

public class FlinkApp {
    static final String KAFKA_BOOTSTRAP_SERVERS = "kafka.confluent.svc.cluster.local:9071";
    static final String SCHEMA_REGISTRY_URL = "http://schemaregistry.confluent.svc.cluster.local:8081";
    static final String INPUT_TOPIC = "orders";
    static final String OUTPUT_TOPIC = "orders-statistics-last-hour-tableapi";
    private static final String OUTPUT_TABLE = "orders_statistics";

    static Schema sourceSchema() {
        return Schema.newBuilder()
                .column("ordertime", DataTypes.BIGINT().notNull())
                .column("orderunits", DataTypes.DOUBLE().notNull())
                .columnByExpression("order_time", "TO_TIMESTAMP_LTZ(ordertime, 3)")
                .watermark("order_time", "order_time - INTERVAL '5' SECOND")
                .build();
    }

    private static Schema outputSchema() {
        return Schema.newBuilder()
                .column("window_start", DataTypes.TIMESTAMP(3).notNull())
                .column("window_end", DataTypes.TIMESTAMP(3).notNull())
                .column("min_orderunits", DataTypes.DOUBLE().notNull())
                .column("max_orderunits", DataTypes.DOUBLE().notNull())
                .column("mean_orderunits", DataTypes.DOUBLE().notNull())
                .build();
    }

    public void run() {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.enableCheckpointing(Duration.ofMinutes(1).toMillis());
        StreamTableEnvironment tableEnv = StreamTableEnvironment.create(env);
        tableEnv.getConfig().setLocalTimeZone(ZoneOffset.UTC);
        createPipeline(tableEnv).execute();
    }

    static TablePipeline createPipeline(TableEnvironment tableEnv) {
        tableEnv.createTemporaryTable(INPUT_TOPIC, TableDescriptor.forConnector("kafka")
                .schema(sourceSchema())
                .option("topic", INPUT_TOPIC)
                .option("properties.bootstrap.servers", KAFKA_BOOTSTRAP_SERVERS)
                .option("properties.group.id", "orders-statistics-tableapi")
                .option("scan.startup.mode", "earliest-offset")
                .option("value.format", "avro-confluent")
                .option("value.avro-confluent.url", SCHEMA_REGISTRY_URL)
                .build());
        tableEnv.createTemporaryTable(OUTPUT_TABLE, TableDescriptor.forConnector("kafka")
                .schema(outputSchema())
                .option("topic", OUTPUT_TOPIC)
                .option("properties.bootstrap.servers", KAFKA_BOOTSTRAP_SERVERS)
                .option("sink.delivery-guarantee", "at-least-once")
                .option("value.format", "avro-confluent")
                .option("value.avro-confluent.url", SCHEMA_REGISTRY_URL)
                .option("value.avro-confluent.subject", OUTPUT_TOPIC + "-value")
                .build());
        return statistics(tableEnv.from(INPUT_TOPIC)).insertInto(OUTPUT_TABLE);
    }

    static Table statistics(Table orders) {
        return orders
                .window(
                        Slide.over(lit(60).minutes())
                                .every(lit(1).minutes())
                                .on($("order_time"))
                                .as("slidingWindow")
                )
                .groupBy($("slidingWindow"))
                .select(
                        $("slidingWindow").start().as("window_start"),
                        $("slidingWindow").end().as("window_end"),
                        $("orderunits").min().as("min_orderunits"),
                        $("orderunits").max().as("max_orderunits"),
                        $("orderunits").avg().as("mean_orderunits"));
    }

    public static void main(String[] args) {
        new FlinkApp().run();
    }
}
