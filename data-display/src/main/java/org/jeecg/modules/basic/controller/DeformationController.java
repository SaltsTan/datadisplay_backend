package org.jeecg.modules.basic.controller;

import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.basic.dto.PointDTO;
import org.jeecg.modules.basic.dto.SensorCalculationRequest;
import org.jeecg.modules.basic.job.BaselineDataCleanupJob;
import org.jeecg.modules.basic.job.DeformationDataPushJob;
import org.jeecg.modules.basic.service.ISensorCalculationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 专门用于提供形变与应变计算数据的接口
 */
@RestController
@RequestMapping("/deformation")
@Api(tags="DeformationController")
public class DeformationController {

    @Autowired
    private ISensorCalculationService sensorCalculationService;

    @Autowired
    private DeformationDataPushJob deformationDataPushJob;

    @Autowired
    private BaselineDataCleanupJob baselineDataCleanupJob;

    @Autowired
    private org.jeecg.modules.basic.dss.service.DssDataSaveService dssDataSaveService;

    @Autowired
    private org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate;

    /**
     * 1. 获取指定单个排体的形变数据
     * 返回结构: [ {x:0, y:0, strain:..., deformation:...}, ... ]
     * 
     * @deprecated 该接口已被 /surface/single 替代，建议使用新的曲面可视化接口
     * @see org.jeecg.modules.basic.controller.SurfaceGenerationController#single
     */
    @Deprecated
    @PostMapping("/calculateSingle")
    @ApiOperation(value="单个排体数据(已废弃)", notes="该接口已废弃，请使用 /surface/single 获取曲面数据")
    public Result<List<PointDTO>> calculateSingle(@RequestBody SensorCalculationRequest request) {
        if (request.getTime1() == null || request.getTime2() == null || request.getRowBody() == null) {
            return Result.error("参数不完整，必须传入 time1, time2, rowBody");
        }

        try {
            List<PointDTO> data = sensorCalculationService.calculateSingleRowDeformation(
                    request.getTime1(), request.getTime2(), request.getRowBody());
            return Result.OK("计算成功", data);
        } catch (Exception e) {
            e.printStackTrace();
            return Result.error("计算异常: " + e.getMessage());
        }
    }

    /**
     * 2. 获取全部(19~25号)排体的形变数据 (新增需求)
     * 返回结构: { "19": [{x:0...}...], "20": [{x:0...}...] }
     * 
     * @deprecated 该接口已被 /surface/all 替代，建议使用新的曲面可视化接口
     * @see org.jeecg.modules.basic.controller.SurfaceGenerationController#all
     */
    @Deprecated
    @PostMapping("/calculateAll")
    @ApiOperation(value="排体数据(已废弃)", notes="该接口已废弃，请使用 /surface/all 获取曲面数据")
    public Result<Map<String, List<PointDTO>>> calculateAll(@RequestBody SensorCalculationRequest request) {
        if (request.getTime1() == null || request.getTime2() == null) {
            return Result.error("参数不完整，必须传入 time1, time2");
        }

        try {
            Map<String, List<PointDTO>> mapData = sensorCalculationService.calculateAllRowsDeformation(
                    request.getTime1(), request.getTime2());
            return Result.OK("计算成功", mapData);
        } catch (Exception e) {
            e.printStackTrace();
            return Result.error("全部排体计算异常: " + e.getMessage());
        }
    }

    @PostMapping("/send")
    @ApiOperation(value="主动推送", notes="主动推送")
    public Result<String> send(String dateStr) {
        deformationDataPushJob.executePushDataTask(dateStr);
        return Result.OK("执行推送成功!");
    }

    @PostMapping("/batchSend")
    @ApiOperation(value="主动批量推送", notes="主动批量推送")
    public Result<String> batchSend(String startDateStr, String endDateStr) {
        deformationDataPushJob.executePushDataTaskForRange(startDateStr, endDateStr);
        return Result.OK("执行推送成功!");
    }

    @PostMapping("/baselineCleanup")
    @ApiOperation(value="历史数据滚动基准清洗", notes="对各通道从基准时段开始逐条比对修正超阈值数据")
    public Result<String> baselineCleanup() {
        new Thread(() -> baselineDataCleanupJob.execute()).start();
        return Result.OK("基准清洗已启动，请查看日志确认进度");
    }

    @GetMapping("/baseline/query")
    @ApiOperation(value="查询基准波长缓存", notes="返回各通道的基准波长数组前5后5点以及统计信息")
    public Result<Map<String, Object>> queryBaseline() {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        java.util.Set<String> keys = stringRedisTemplate.keys("baseline:wl:*");
        if (keys != null) {
            for (String key : keys) {
                String ch = key.replace("baseline:wl:", "");
                String json = stringRedisTemplate.opsForValue().get(key);
                if (json == null) continue;
                try {
                    double[] arr = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, double[].class);
                    Map<String, Object> info = new java.util.LinkedHashMap<>();
                    info.put("count", arr.length);
                    info.put("min", Math.round(java.util.Arrays.stream(arr).min().orElse(0) * 10000.0) / 10000.0);
                    info.put("max", Math.round(java.util.Arrays.stream(arr).max().orElse(0) * 10000.0) / 10000.0);
                    info.put("avg", Math.round(java.util.Arrays.stream(arr).average().orElse(0) * 10000.0) / 10000.0);
                    int n = arr.length;
                    double[] head = java.util.Arrays.copyOfRange(arr, 0, Math.min(5, n));
                    double[] tail = java.util.Arrays.copyOfRange(arr, Math.max(0, n - 5), n);
                    info.put("head5", head);
                    info.put("tail5", tail);
                    result.put(ch, info);
                } catch (Exception ignored) {}
            }
        }
        return Result.OK(result.isEmpty() ? "无基准缓存" : "成功", result);
    }

    @GetMapping("/baseline/rolling")
    @ApiOperation(value="查询滚动基准缓存", notes="返回各通道的滚动基准数组前5后5点")
    public Result<Map<String, Object>> queryRollingBaseline() {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        java.util.Set<String> keys = stringRedisTemplate.keys("baseline:rolling:*");
        if (keys != null) {
            for (String key : keys) {
                String ch = key.replace("baseline:rolling:", "");
                String json = stringRedisTemplate.opsForValue().get(key);
                if (json == null) continue;
                try {
                    double[] arr = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, double[].class);
                    Map<String, Object> info = new java.util.LinkedHashMap<>();
                    info.put("count", arr.length);
                    int n = arr.length;
                    info.put("head5", java.util.Arrays.copyOfRange(arr, 0, Math.min(5, n)));
                    info.put("tail5", java.util.Arrays.copyOfRange(arr, Math.max(0, n - 5), n));
                    result.put(ch, info);
                } catch (Exception ignored) {}
            }
        }
        return Result.OK(result.isEmpty() ? "无滚动基准" : "成功", result);
    }

    @PostMapping("/baseline/init")
    @ApiOperation(value="初始化滚动基准缓存", notes="对所有通道,若Redis无基准则从DB最近3条加载")
    public Result<String> initRollingBaseline() {
        int count = 0;
        for (int ch = 1; ch <= 15; ch++) {
            String key = "baseline:rolling:" + ch;
            double[] baseline = dssDataSaveService.loadBaselineFromDB(ch);
            if (baseline.length > 0) {
                try {
                    stringRedisTemplate.opsForValue().set(key,
                            new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(baseline));
                    count++;
                } catch (Exception e) {
                    // skip
                }
            }
        }
        return Result.OK("已初始化 " + count + " 个通道的滚动基准");
    }
}