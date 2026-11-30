package org.jeecg.modules.basic.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jeecg.modules.basic.entity.BasicData;
import org.jeecg.modules.basic.mapper.BasicDataMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 历史数据滚动基准清洗任务（手动触发）
 *
 * 对每个通道，从 2026-01-07 00:00~02:00 的基准数据开始，
 * 逐条向后比对修正，滚动更新基准。
 */
@Component
@EnableScheduling
public class BaselineDataCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(BaselineDataCleanupJob.class);

    private static final String BASE_START = "2026-01-07 00:00:00";
    private static final String BASE_END   = "2026-01-07 02:00:00";
    @Value("${baseline.filter.threshold:2.0}")
    private double threshold;
    private static final String REDIS_BASELINE_PREFIX = "baseline:rolling:";

    @Resource
    private BasicDataMapper basicDataMapper;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 手动调用执行全量历史数据清洗
     */
    private static final int BATCH_SIZE = 1000;

    @Scheduled(cron = "0 0 * * * *")
    public void execute() {
        log.info("=== 开始历史数据滚动基准清洗 ===");
        log.info("基准时段: {} ~ {}, 阈值: {}nm, 每批: {}条", BASE_START, BASE_END, threshold, BATCH_SIZE);

        for (int channel = 1; channel <= 15; channel++) {
            try {
                cleanupChannel(channel);
            } catch (Exception e) {
                log.error("清洗通道 {} 失败", channel, e);
            }
        }

        log.info("=== 历史数据清洗完成 ===");
    }

    private void cleanupChannel(int channel) {
        // 1. 查询基准时段内所有记录，计算初始基准
        List<BasicData> baseRecords = basicDataMapper.selectList(
                new LambdaQueryWrapper<BasicData>()
                        .eq(BasicData::getChannel, channel)
                        .ge(BasicData::getTime, BASE_START)
                        .le(BasicData::getTime, BASE_END)
                        .orderByAsc(BasicData::getTime));

        if (baseRecords.isEmpty()) {
            log.info("通道 {}: 基准时段无数据，跳过", channel);
            return;
        }

        double[] baseline = computeAverage(baseRecords);
        log.info("通道 {}: 基准 = avg({}条记录, {}点)", channel, baseRecords.size(), baseline.length);

        // 2. 按时间分批查询，逐批处理（避免一次性加载全部数据）
        int updatedCount = 0, count = 0, batchNo = 0;
        double[] prev1 = null, prev2 = null;
        String cursorTime = BASE_END;

        while (true) {
            List<BasicData> batch = basicDataMapper.selectList(
                    new LambdaQueryWrapper<BasicData>()
                            .eq(BasicData::getChannel, channel)
                            .gt(BasicData::getTime, cursorTime)
                            .orderByAsc(BasicData::getTime)
                            .last("LIMIT " + BATCH_SIZE));
            if (batch.isEmpty()) break;
            batchNo++;
            if (batchNo == 1) log.info("通道 {}: 开始逐批清洗...", channel);

            for (BasicData r : batch) {
                count++;
                if (count % 10000 == 0) {
                    log.info("通道 {}: 已处理 {} 条, 当前时间: {}", channel, count, r.getTime());
                }

                double[] current = parseWavelength(r);
                if (current == null || current.length == 0) continue;

                List<Double> corrected = compareAndReplace(current, baseline);
                int replaced = countDifferences(current, corrected);

                if (replaced > 0) {
                    r.setWavelength(joinArray(corrected));
                    r.setNumber(corrected.size());
                    basicDataMapper.updateById(r);
                    updatedCount++;
                }

                // 滚动基准
                double[] currentArr = corrected.stream().mapToDouble(Double::doubleValue).toArray();
                if (prev2 != null) {
                    baseline = averageThree(currentArr, prev1, prev2);
                }
                prev2 = prev1;
                prev1 = currentArr;
                cursorTime = r.getTime();
            }
        }

        // 4. 将最终基准写入 Redis
        try {
            stringRedisTemplate.opsForValue().set(
                    REDIS_BASELINE_PREFIX + channel,
                    objectMapper.writeValueAsString(baseline));
        } catch (Exception e) {
            log.error("写入Redis基准失败 channel={}", channel, e);
        }

        log.info("通道 {}: 清洗完成, 已处理 {} 条, 修正 {} 条, 截止时间: {}",
                channel, count, updatedCount, count > 0 ? cursorTime : "N/A");
    }

    // ==================== 工具方法 ====================

    private double[] parseWavelength(BasicData r) {
        String wl = r.getWavelength();
        if (wl == null || wl.isEmpty()) return null;
        String[] parts = wl.split("/");
        double[] vals = new double[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try { vals[i] = Double.parseDouble(parts[i]); }
            catch (NumberFormatException e) { vals[i] = 0; }
        }
        return vals;
    }

    private double[] computeAverage(List<BasicData> records) {
        List<double[]> all = new ArrayList<>();
        int maxLen = 0;
        for (BasicData r : records) {
            double[] w = parseWavelength(r);
            if (w != null) { all.add(w); maxLen = Math.max(maxLen, w.length); }
        }
        double[] avg = new double[maxLen];
        for (int i = 0; i < maxLen; i++) {
            double sum = 0; int cnt = 0;
            for (double[] w : all) {
                if (i < w.length) { sum += w[i]; cnt++; }
            }
            avg[i] = cnt > 0 ? sum / cnt : 0;
        }
        return avg;
    }

    private double[] averageThree(double[] a, double[] b, double[] c) {
        int len = Math.max(Math.max(a.length, b.length), c.length);
        double[] avg = new double[len];
        for (int i = 0; i < len; i++) {
            double sum = 0; int cnt = 0;
            if (i < a.length) { sum += a[i]; cnt++; }
            if (i < b.length) { sum += b[i]; cnt++; }
            if (i < c.length) { sum += c[i]; cnt++; }
            avg[i] = cnt > 0 ? sum / cnt : 0;
        }
        return avg;
    }

    private List<Double> compareAndReplace(double[] data, double[] baseline) {
        List<Double> result = new ArrayList<>(data.length);
        for (int i = 0; i < data.length; i++) {
            if (i < baseline.length && Math.abs(data[i] - baseline[i]) > threshold) {
                result.add(baseline[i]);
            } else {
                result.add(data[i]);
            }
        }
        return result;
    }

    private int countDifferences(double[] original, List<Double> corrected) {
        int cnt = 0;
        for (int i = 0; i < Math.min(original.length, corrected.size()); i++) {
            if (Math.abs(original[i] - corrected.get(i)) > 0.0001) cnt++;
        }
        return cnt;
    }

    private String joinArray(List<Double> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append("/");
            sb.append(String.format("%.4f", list.get(i)));
        }
        return sb.toString();
    }
}
