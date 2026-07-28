package org.jeecg.modules.basic.dto;

import lombok.Data;

/**
 * 传感器原始数据导出 DTO
 * 包含截取后每个点位的原始波长、波长差值和应变值
 *
 * @author Senior Developer
 * @date 2026-05-20
 */
@Data
public class SensorRawDataDTO {

    /** 排体号 */
    private String rowBody;

    /** 通道名 (如 CH9, CH10) */
    private String channel;

    /** 所属边名称 (大U左侧/大U右侧/大U横边/小U左侧/小U右侧/小U横边) */
    private String edgeName;

    /** 截取后的点位索引 (从0开始) */
    private int pointIndex;

    /** X坐标 (m) */
    private double originalX;

    /** Y坐标 (m) */
    private double originalY;

    /** 经度（可为空） */
    private Double lon;

    /** 纬度（可为空） */
    private Double lat;

    /** time1 原始波长 (nm) */
    private double wavelength1;

    /** time2 原始波长 (nm) */
    private double wavelength2;

    /** 波长变化量 = wave2 - wave1 (nm) */
    private double wavelengthDiff;

    /** 应变值 = (wave2 - wave1) * 1000 / 1.2 (με) */
    private double strain;
}
