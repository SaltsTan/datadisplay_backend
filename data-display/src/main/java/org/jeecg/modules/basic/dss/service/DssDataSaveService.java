package org.jeecg.modules.basic.dss.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jeecg.modules.basic.dss.DssMessage;
import org.jeecg.modules.basic.entity.BasicData;
import org.jeecg.modules.basic.mapper.BasicDataMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * DSS 数据保存服务
 */
@Service
public class DssDataSaveService {

    private static final Logger log = LoggerFactory.getLogger(DssDataSaveService.class);
    private static final String REDIS_BASELINE_PREFIX = "baseline:rolling:";

    @org.springframework.beans.factory.annotation.Value("${baseline.filter.threshold:2.0}")
    private float thresholdNm;

    private static final int DEDUP_MAX_SIZE = 10000;
    private final Map<String, Boolean> dedupCache = Collections.synchronizedMap(
            new LinkedHashMap<String, Boolean>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > DEDUP_MAX_SIZE;
                }
            });

    @Resource
    private BasicDataMapper basicDataMapper;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public void saveDataMessage(DssMessage msg) {
        if (msg == null || !msg.isDataMessage()) return;

        List<Float> values = msg.getDataValues();
        List<Float> positions = msg.getDataPointPositions();
        if (values == null || values.isEmpty()) {
            log.warn("DSS 202 消息无数据值，跳过: UUID={}", msg.getMessageId());
            return;
        }

        String dedupKey = msg.getDeviceId() + "_" + msg.getChannel() + "_" + msg.getTimestamp();
        if (dedupCache.containsKey(dedupKey)) {
            log.debug("DSS 消息重复，已跳过: key={}", dedupKey);
            return;
        }

        int dbChannel = msg.getChannel() + 1;

        // 滚动基准逐点比对
        List<Float> validated = compareWithBaseline(dbChannel, values);

        String time = parseTimestamp(msg.getTimestamp());
        BasicData entity = new BasicData();
        entity.setTime(time);
        entity.setDeviceid(String.valueOf(msg.getDeviceId()));
        entity.setChannel(dbChannel);
        entity.setNumber(msg.getDataPointCount());
        entity.setDistance(joinFloats(positions, "/"));
        entity.setWavelength(joinFloats(validated, "/"));

        basicDataMapper.insert(entity);

        // 更新 Redis 滚动基准: newBaseline = (current + 2*oldBaseline) / 3
        updateRollingBaseline(dbChannel, validated);

        dedupCache.put(dedupKey, Boolean.TRUE);

        log.info("DSS 数据已入库: 设备={}, 通道={}, 点数={}, 时间={}",
                entity.getDeviceid(), entity.getChannel(), entity.getNumber(), time);
    }

    /**
     * 逐点滚动基准比对: |new - baseline| > 2nm → 用基准值替换
     */
    private List<Float> compareWithBaseline(int channel, List<Float> newValues) {
        String key = REDIS_BASELINE_PREFIX + channel;
        String json = stringRedisTemplate.opsForValue().get(key);
        if (json == null || json.isEmpty()) return newValues;

        double[] baseline;
        try { baseline = objectMapper.readValue(json, double[].class); }
        catch (Exception e) { log.warn("解析滚动基准失败 channel={}", channel); return newValues; }

        List<Float> result = new ArrayList<>(newValues.size());
        int replaced = 0;
        for (int i = 0; i < newValues.size(); i++) {
            float newVal = newValues.get(i);
            if (i < baseline.length && Math.abs(newVal - baseline[i]) > thresholdNm) {
                result.add((float) baseline[i]);
                replaced++;
            } else {
                result.add(newVal);
            }
        }
        if (replaced > 0) {
            log.info("滚动比对 通道{}: {}/{} 点超阈值被替换", channel, replaced, newValues.size());
        }
        return result;
    }

    /**
     * 更新滚动基准: newBaseline = (corrected + 2 × oldBaseline) / 3
     */
    private void updateRollingBaseline(int channel, List<Float> corrected) {
        String key = REDIS_BASELINE_PREFIX + channel;
        String oldJson = stringRedisTemplate.opsForValue().get(key);
        double[] newBaseline = new double[corrected.size()];
        for (int i = 0; i < corrected.size(); i++) {
            newBaseline[i] = corrected.get(i);
        }

        if (oldJson != null && !oldJson.isEmpty()) {
            try {
                double[] oldBaseline = objectMapper.readValue(oldJson, double[].class);
                for (int i = 0; i < Math.min(newBaseline.length, oldBaseline.length); i++) {
                    newBaseline[i] = (corrected.get(i) + 2.0 * oldBaseline[i]) / 3.0;
                }
            } catch (Exception ignored) {}
        }

        try {
            stringRedisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(newBaseline));
        } catch (Exception e) {
            log.error("更新滚动基准失败 channel={}", channel, e);
        }
    }

    // ==================== 工具方法 ====================

    static String parseTimestamp(String ts) {
        if (ts == null || ts.length() < 14) {
            return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        }
        try {
            String t = ts.replace("_", "");
            String y = t.substring(0, 4), M = t.substring(4, 6), d = t.substring(6, 8);
            String h = t.substring(8, 10), m = t.substring(10, 12), s = t.substring(12, 14);
            return String.format("%s-%s-%s %s:%s:%s", y, M, d, h, m, s);
        } catch (Exception e) {
            log.warn("DSS 时间戳解析失败: {}", ts);
            return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        }
    }

    static String joinFloats(List<Float> list, String delimiter) {
        if (list == null || list.isEmpty()) return "";
        return list.stream()
                .map(f -> f == null ? "0" : (f == Math.floor(f) && f % 1 == 0
                        ? String.format("%.1f", f) : String.format("%.4f", f)))
                .collect(Collectors.joining(delimiter));
    }
}
