package com.example.perfmonitor;

import me.lucko.spark.api.Spark;
import me.lucko.spark.api.SparkProvider;
import me.lucko.spark.api.statistic.StatisticWindow.MillisPerTick;
import me.lucko.spark.api.statistic.StatisticWindow.TicksPerSecond;
import me.lucko.spark.api.statistic.misc.DoubleAverageInfo;
import me.lucko.spark.api.statistic.types.DoubleStatistic;
import me.lucko.spark.api.statistic.types.GenericStatistic;

final class SparkIntegration {

    private final Spark spark;

    SparkIntegration() {
        this.spark = SparkProvider.get();
    }

    Double tps() {
        try {
            DoubleStatistic<TicksPerSecond> stat = spark.tps();
            return stat == null ? null : stat.poll(TicksPerSecond.SECONDS_10);
        } catch (Throwable t) {
            return null;
        }
    }

    double[] mspt() {
        try {
            GenericStatistic<DoubleAverageInfo, MillisPerTick> stat = spark.mspt();
            if (stat == null) {
                return null;
            }
            DoubleAverageInfo info = stat.poll(MillisPerTick.SECONDS_10);
            return new double[]{info.mean(), info.max()};
        } catch (Throwable t) {
            return null;
        }
    }
}
