package org.jeecg.modules.basic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jeecg.modules.basic.entity.BasicData;
import org.jeecg.modules.basic.entity.BasicDefaultValue;
import org.jeecg.modules.basic.mapper.BasicDataMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 基准波长对比 + 异常点剔除服务
 *
 * 每天凌晨从 basic_default_value 读取基准时间段，
 * 计算各通道逐点平均波长存入 Redis。
 * 反演前调用 filter() 对波长数组做异常检测与替换。
 */
@Service
public class BaselineWavelengthService {

    private static final Logger log = LoggerFactory.getLogger(BaselineWavelengthService.class);
    private static final String REDIS_KEY_PREFIX = "baseline:wl:";

    @Value("${baseline.filter.threshold:2.0}")
    private double threshold;

    @Resource
    private BasicDataMapper basicDataMapper;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private ObjectMapper objectMapper;

    @Resource
    private IBasicDefaultValueService basicDefaultValueService;

    /**
     * 启动时若 Redis 无缓存则立即构建一次
     */
    @PostConstruct
    public void init() {
//        if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(REDIS_KEY_PREFIX + "built"))) {
//            log.info("基准波长缓存已存在，跳过构建");
//            return;
//        }
//        log.info("基准波长缓存不存在，启动时构建...");
        buildBaseline();
    }

    /**
     * 每天凌晨 0:00 构建基准波长
     */
    @Scheduled(cron = "0 0 0 * * ?")
    public void scheduledBuild() {
        log.info("定时任务: 构建基准波长");
        buildBaseline();
    }

    /**
     * 手动触发构建
     *
     * basic_default_value id=1~7 对应 19~25 号排体，
     * 每条记录有各自的 basic_time_start / basic_time_end，
     * 按各排体的基准时间段分别查询并计算基准波长。
     */
    public void buildBaseline() {
        try {
            // 查询所有配置了基准时间段的排体 (id=1~7 对应 19~25号)
            List<BasicDefaultValue> configs = basicDefaultValueService.list(
                    new LambdaQueryWrapper<BasicDefaultValue>()
                            .isNotNull(BasicDefaultValue::getBasicTimeStart)
                            .isNotNull(BasicDefaultValue::getBasicTimeEnd));

            if (configs == null || configs.isEmpty()) {
                log.warn("基准时间段未配置 (basic_default_value 无 basic_time_start/end)");
                return;
            }

            int totalChannels = 0;
            for (BasicDefaultValue config : configs) {
                String rowBody = config.getPaitiNo();
                String start = config.getBasicTimeStart();
                String end = config.getBasicTimeEnd();
                if (rowBody == null || start == null || end == null) continue;
                log.info("排体{} 基准时间段: {} ~ {}", rowBody, start, end);

                // 查询该排体基准时间段内所有记录
                List<BasicData> records = basicDataMapper.selectList(
                        new LambdaQueryWrapper<BasicData>()
                                .ge(BasicData::getTime, start)
                                .le(BasicData::getTime, end)
                                .orderByAsc(BasicData::getChannel));

                // 按通道分组
                Map<Integer, List<double[]>> channelWaves = new LinkedHashMap<>();
                for (BasicData r : records) {
                    String wl = r.getWavelength();
                    if (wl == null || wl.isEmpty()) continue;
                    String[] parts = wl.split("/");
                    double[] vals = new double[parts.length];
                    for (int i = 0; i < parts.length; i++) {
                        try { vals[i] = Double.parseDouble(parts[i]); }
                        catch (NumberFormatException e) { vals[i] = 0; }
                    }
                    channelWaves.computeIfAbsent(r.getChannel(), k -> new ArrayList<>()).add(vals);
                }

                // 逐通道逐点求平均 → 写入 Redis
                for (Map.Entry<Integer, List<double[]>> entry : channelWaves.entrySet()) {
                    int channel = entry.getKey();
                    List<double[]> wavesList = entry.getValue();
                    int maxLen = wavesList.stream().mapToInt(w -> w.length).max().orElse(0);
                    double[] avg = new double[maxLen];
                    for (int i = 0; i < maxLen; i++) {
                        double sum = 0;
                        int count = 0;
                        for (double[] w : wavesList) {
                            if (i < w.length) { sum += w[i]; count++; }
                        }
                        avg[i] = count > 0 ? sum / count : 0;
                    }
                    String key = REDIS_KEY_PREFIX + channel;
                    stringRedisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(avg), 7, TimeUnit.DAYS);
                    totalChannels++;
                }
            }

            stringRedisTemplate.opsForValue().set(REDIS_KEY_PREFIX + "built", "true", 7, TimeUnit.DAYS);
            log.info("基准波长构建完成: {} 个通道 ({} 个排体)", totalChannels, configs.size());
        } catch (Exception e) {
            log.error("构建基准波长失败", e);
        }
    }

    /**
     * 对波长数组执行基准对比 + 异常剔除
     *
     * @param channel    通道号
     * @param wavelength 近三条平均波长数组 (nm)
     * @return 剔除异常后的波长数组
     */
    public double[] filter(int channel, double[] wavelength) {
        if (wavelength == null || wavelength.length == 0) return wavelength;

        // 从 Redis 读取基准
        String key = REDIS_KEY_PREFIX + channel;
        String json = stringRedisTemplate.opsForValue().get(key);
        if (json == null || json.isEmpty()) return wavelength;

        double[] baseline;
        try {
            baseline = objectMapper.readValue(json, double[].class);
        } catch (Exception e) {
            log.warn("解析基准波长缓存失败 channel={}", channel);
            return wavelength;
        }

        int n = Math.min(wavelength.length, baseline.length);

        // Step 1: 标记异常点
        boolean[] abnormal = new boolean[n];
        for (int i = 0; i < n; i++) {
            abnormal[i] = Math.abs(wavelength[i] - baseline[i]) > threshold;
        }

        // Step 2: 分类替换
        double[] result = new double[wavelength.length];
        System.arraycopy(wavelength, 0, result, 0, wavelength.length);
        int isolatedCount = 0, continuousCount = 0;

        for (int i = 0; i < n; i++) {
            if (!abnormal[i]) continue;

            boolean leftOk  = (i > 0) && !abnormal[i - 1];
            boolean rightOk = (i < n - 1) && !abnormal[i + 1];

            if (leftOk && rightOk) {
                // 孤立异常 → 邻点插值
                result[i] = (wavelength[i - 1] + wavelength[i + 1]) / 2.0;
                isolatedCount++;
            } else {
                // 连续异常 → 替换为基准值
                result[i] = baseline[i];
                continuousCount++;
            }
        }

        if (isolatedCount + continuousCount > 0) {
            log.info("基准剔除 通道{}: 孤立{} 连续{} / {}点", channel, isolatedCount, continuousCount, n);
        }
        return result;
    }
}
