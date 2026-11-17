package com.ibm.flink.examples;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericRecord;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.functions.AggregateFunction;
import org.apache.flink.api.common.serialization.DeserializationSchema;
import org.apache.flink.api.common.typeinfo.TypeInformation;
import org.apache.flink.connector.base.DeliveryGuarantee;
import org.apache.flink.connector.kafka.sink.KafkaRecordSerializationSchema;
import org.apache.flink.connector.kafka.sink.KafkaSink;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer;
import org.apache.flink.connector.kafka.source.reader.deserializer.KafkaRecordDeserializationSchema;
import org.apache.flink.formats.avro.typeutils.GenericRecordAvroTypeInfo;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessAllWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.SlidingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;
import org.apache.kafka.clients.consumer.ConsumerRecord;

import io.confluent.kafka.serializers.KafkaAvroDeserializer;
import io.confluent.kafka.serializers.KafkaAvroSerializer;

public final class FlinkApp {
    static final String KAFKA_BOOTSTRAP_SERVERS = "kafka.confluent.svc.cluster.local:9071";
    static final String SCHEMA_REGISTRY_URL = "http://schemaregistry.confluent.svc.cluster.local:8081";
    static final String INPUT_TOPIC = "orders";
    static final String OUTPUT_TOPIC = "orders-statistics-last-hour-datastreamapi";

    static final Schema OUTPUT_SCHEMA = new Schema.Parser().parse("""
            {
              "type": "record",
              "name": "OrdersStatisticsLastHour",
              "namespace": "com.ibm.flink.examples",
              "fields": [
                {"name": "window_start", "type": {"type": "long", "logicalType": "timestamp-millis"}},
                {"name": "window_end", "type": {"type": "long", "logicalType": "timestamp-millis"}},
                {"name": "min_orderunits", "type": "double"},
                {"name": "max_orderunits", "type": "double"},
                {"name": "mean_orderunits", "type": "double"}
              ]
            }
            """);

    static final TypeInformation<GenericRecord> OUTPUT_TYPE = new GenericRecordAvroTypeInfo(OUTPUT_SCHEMA);

    private FlinkApp() {
    }

    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.enableCheckpointing(Duration.ofMinutes(1).toMillis());

        KafkaSource<OrderEvent> source = KafkaSource.<OrderEvent>builder()
                .setBootstrapServers(KAFKA_BOOTSTRAP_SERVERS)
                .setTopics(INPUT_TOPIC)
                .setGroupId("orders-statistics-datastreamapi")
                .setStartingOffsets(OffsetsInitializer.earliest())
                .setDeserializer(new OrderEventDeserializationSchema())
                .build();

        WatermarkStrategy<OrderEvent> watermarks = WatermarkStrategy
                .<OrderEvent>forBoundedOutOfOrderness(Duration.ofSeconds(5))
                .withTimestampAssigner((event, timestamp) -> event.ordertime);

        DataStream<GenericRecord> statistics = env
                .fromSource(source, watermarks, "orders")
                .windowAll(SlidingEventTimeWindows.of(
                    Duration.ofHours(1),
                    Duration.ofMinutes(1)))
                .aggregate(new OrderUnitsAggregate(), new WindowStatisticsFunction())
                .returns(OUTPUT_TYPE);

        KafkaRecordSerializationSchema<GenericRecord> recordSerializer =
                KafkaRecordSerializationSchema.<GenericRecord>builder()
                        .setTopic(OUTPUT_TOPIC)
                        .setKafkaValueSerializer(KafkaAvroSerializer.class,
                                Map.of("schema.registry.url", SCHEMA_REGISTRY_URL))
                        .build();

        KafkaSink<GenericRecord> sink = KafkaSink.<GenericRecord>builder()
                .setBootstrapServers(KAFKA_BOOTSTRAP_SERVERS)
                .setRecordSerializer(recordSerializer)
                .setDeliveryGuarantee(DeliveryGuarantee.AT_LEAST_ONCE)
                .build();

        statistics.sinkTo(sink).name(OUTPUT_TOPIC);
        env.execute("Orders statistics (DataStream API)");
    }

    static GenericRecord createOutputRecord(OrderUnitsAccumulator aggregate, TimeWindow window) {
        GenericRecord record = new GenericData.Record(OUTPUT_SCHEMA);
        record.put("window_start", window.getStart());
        record.put("window_end", window.getEnd());
        record.put("min_orderunits", aggregate.minOrderunits);
        record.put("max_orderunits", aggregate.maxOrderunits);
        record.put("mean_orderunits", aggregate.sumOrderunits / aggregate.count);
        return record;
    }

    public static final class OrderEvent {
        public long ordertime;
        public double orderunits;

        public OrderEvent() {
        }

        OrderEvent(long ordertime, double orderunits) {
            this.ordertime = ordertime;
            this.orderunits = orderunits;
        }
    }

    static final class OrderUnitsAccumulator {
        double minOrderunits = Double.POSITIVE_INFINITY;
        double maxOrderunits = Double.NEGATIVE_INFINITY;
        double sumOrderunits;
        long count;
    }

    static final class OrderUnitsAggregate
            implements AggregateFunction<OrderEvent, OrderUnitsAccumulator, OrderUnitsAccumulator> {
        @Override
        public OrderUnitsAccumulator createAccumulator() {
            return new OrderUnitsAccumulator();
        }

        @Override
        public OrderUnitsAccumulator add(OrderEvent event, OrderUnitsAccumulator aggregate) {
            aggregate.minOrderunits = Math.min(aggregate.minOrderunits, event.orderunits);
            aggregate.maxOrderunits = Math.max(aggregate.maxOrderunits, event.orderunits);
            aggregate.sumOrderunits += event.orderunits;
            aggregate.count++;
            return aggregate;
        }

        @Override
        public OrderUnitsAccumulator getResult(OrderUnitsAccumulator aggregate) {
            return aggregate;
        }

        @Override
        public OrderUnitsAccumulator merge(OrderUnitsAccumulator left, OrderUnitsAccumulator right) {
            left.minOrderunits = Math.min(left.minOrderunits, right.minOrderunits);
            left.maxOrderunits = Math.max(left.maxOrderunits, right.maxOrderunits);
            left.sumOrderunits += right.sumOrderunits;
            left.count += right.count;
            return left;
        }
    }

    private static final class OrderEventDeserializationSchema
            implements KafkaRecordDeserializationSchema<OrderEvent>, AutoCloseable {
        private transient KafkaAvroDeserializer deserializer;

        @Override
        public void open(DeserializationSchema.InitializationContext context) {
            deserializer = new KafkaAvroDeserializer();
            deserializer.configure(Map.of("schema.registry.url", SCHEMA_REGISTRY_URL), false);
        }

        @Override
        public void deserialize(ConsumerRecord<byte[], byte[]> record, Collector<OrderEvent> output)
                throws IOException {
            if (record.value() == null) {
                return;
            }

            Object value = deserializer.deserialize(record.topic(), record.headers(), record.value());
            if (!(value instanceof GenericRecord avroRecord)) {
                throw new IOException("Expected an Avro record in topic " + record.topic());
            }

            Object ordertime = avroRecord.get("ordertime");
            Object orderunits = avroRecord.get("orderunits");
            if (!(ordertime instanceof Number) || !(orderunits instanceof Number)) {
                throw new IOException("The orders record must contain numeric ordertime and orderunits fields");
            }

            output.collect(new OrderEvent(((Number) ordertime).longValue(), ((Number) orderunits).doubleValue()));
        }

        @Override
        public TypeInformation<OrderEvent> getProducedType() {
            return TypeInformation.of(OrderEvent.class);
        }

        @Override
        public void close() {
            if (deserializer != null) {
                deserializer.close();
            }
        }
    }

    private static final class WindowStatisticsFunction
            extends ProcessAllWindowFunction<OrderUnitsAccumulator, GenericRecord, TimeWindow> {
        @Override
        public void process(Context context, Iterable<OrderUnitsAccumulator> aggregates,
                Collector<GenericRecord> output) {
            OrderUnitsAccumulator aggregate = aggregates.iterator().next();
            output.collect(createOutputRecord(aggregate, context.window()));
        }
    }
}