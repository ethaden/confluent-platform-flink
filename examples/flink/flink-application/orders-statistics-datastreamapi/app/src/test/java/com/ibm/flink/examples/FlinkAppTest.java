package com.ibm.flink.examples;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.apache.avro.generic.GenericRecord;
import org.apache.flink.api.common.ExecutionConfig;
import org.apache.flink.api.common.functions.AggregateFunction;
import org.apache.flink.api.common.typeutils.TypeSerializer;
import org.apache.flink.core.memory.DataInputDeserializer;
import org.apache.flink.core.memory.DataOutputSerializer;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.junit.jupiter.api.Test;

class FlinkAppTest {
    @Test
    void outputRecordSurvivesFlinkCopyAndSerialization() throws Exception {
        FlinkApp.OrderUnitsAggregate aggregate = new FlinkApp.OrderUnitsAggregate();
        FlinkApp.OrderUnitsAccumulator accumulator = aggregate.createAccumulator();
        aggregate.add(new FlinkApp.OrderEvent(1L, 3.0), accumulator);
        aggregate.add(new FlinkApp.OrderEvent(2L, 9.0), accumulator);
        GenericRecord record = FlinkApp.createOutputRecord(accumulator, new TimeWindow(60_000L, 3_660_000L));

        TypeSerializer<GenericRecord> serializer =
                FlinkApp.OUTPUT_TYPE.createSerializer(new ExecutionConfig().getSerializerConfig());
        assertEquals(record, serializer.copy(record));

        DataOutputSerializer output = new DataOutputSerializer(128);
        serializer.serialize(record, output);
        GenericRecord restored = serializer.deserialize(new DataInputDeserializer(output.getCopyOfBuffer()));

        assertEquals(record.getSchema(), restored.getSchema());
        assertEquals(record, restored);
    }

    @Test
    void aggregateTracksMinimumMaximumAndMean() {
        AggregateFunction<FlinkApp.OrderEvent, FlinkApp.OrderUnitsAccumulator, FlinkApp.OrderUnitsAccumulator>
                aggregate = new FlinkApp.OrderUnitsAggregate();
        FlinkApp.OrderUnitsAccumulator accumulator = aggregate.createAccumulator();
        accumulator = aggregate.add(new FlinkApp.OrderEvent(1L, 3.0), accumulator);
        accumulator = aggregate.add(new FlinkApp.OrderEvent(2L, 9.0), accumulator);
        accumulator = aggregate.add(new FlinkApp.OrderEvent(3L, 6.0), accumulator);

        GenericRecord result = FlinkApp.createOutputRecord(accumulator, new TimeWindow(60_000L, 3_660_000L));

        assertEquals(60_000L, result.get("window_start"));
        assertEquals(3_660_000L, result.get("window_end"));
        assertEquals(3.0, result.get("min_orderunits"));
        assertEquals(9.0, result.get("max_orderunits"));
        assertEquals(6.0, result.get("mean_orderunits"));
    }
}