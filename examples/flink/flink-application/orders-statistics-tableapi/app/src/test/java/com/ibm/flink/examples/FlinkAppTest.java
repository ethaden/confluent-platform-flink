package com.ibm.flink.examples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.table.api.Table;
import org.apache.flink.table.api.bridge.java.StreamTableEnvironment;
import org.apache.flink.types.Row;
import org.apache.flink.util.CloseableIterator;
import org.junit.jupiter.api.Test;

class FlinkAppTest {
    @Test
    void kafkaPipelineResolvesSourceSinkFormatsAndEventTime() {
        StreamTableEnvironment tableEnv =
                StreamTableEnvironment.create(StreamExecutionEnvironment.getExecutionEnvironment());

        String plan = FlinkApp.createPipeline(tableEnv).explain();

        assertTrue(plan.contains("orders_statistics"), plan);
        assertTrue(plan.contains("WatermarkAssigner"), plan);
    }

    @Test
    void slidingWindowAggregatesPayloadEventTime() throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        StreamTableEnvironment tableEnv = StreamTableEnvironment.create(env);
        tableEnv.getConfig().setLocalTimeZone(ZoneOffset.UTC);
        Table orders = tableEnv.fromDataStream(
                env.fromCollection(
                        List.of(Row.of(60_000L, 3.0), Row.of(120_000L, 9.0)),
                        Types.ROW_NAMED(new String[] {"ordertime", "orderunits"}, Types.LONG, Types.DOUBLE)),
                FlinkApp.sourceSchema());

        List<Row> matchingWindows = new ArrayList<>();
        try (CloseableIterator<Row> results = FlinkApp.statistics(orders).execute().collect()) {
            while (results.hasNext()) {
                Row result = results.next();
                if (LocalDateTime.of(1970, 1, 1, 0, 0).equals(result.getField(0))) {
                    matchingWindows.add(result);
                }
            }
        }

        assertEquals(List.of(Row.of(
                LocalDateTime.of(1970, 1, 1, 0, 0),
                LocalDateTime.of(1970, 1, 1, 1, 0), 3.0, 9.0, 6.0)), matchingWindows);
    }
}
