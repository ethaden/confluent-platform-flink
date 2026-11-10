package com.ibm.flink.examples;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.apache.avro.generic.GenericRecord;
import org.apache.flink.api.common.functions.AggregateFunction;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.junit.jupiter.api.Test;

class FlinkAppTest {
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