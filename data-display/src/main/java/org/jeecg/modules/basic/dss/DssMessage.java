package org.jeecg.modules.basic.dss;

import java.util.List;

/**
 * DSS 协议消息模型，对应文档《网络外发协议 20250117.docx》定义的帧结构
 */
public class DssMessage {

    // ==================== 通用字段 ====================
    /** 方向：0=上传(设备→平台), 1=下发(平台→设备) */
    private int direction;
    /** 消息类型：201/202/203/204 */
    private int messageType;
    /** 消息唯一标识 UUID 16字节 */
    private String messageId;
    /** 设备类型：201=DSS, 301=DAS */
    private int deviceType;
    /** 设备ID */
    private int deviceId;
    /** 时间戳 YYYYMMDD_hhmmssuuu */
    private String timestamp;

    // ==================== 201 状态消息专用 ====================
    /** 通道数量 */
    private int channelCount;
    /** 设备地址 8字节 */
    private String deviceAddress;
    /** 设备状态：0=离线, 1=在线 */
    private int deviceStatus;
    /** 故障类型：00=正常 */
    private int faultType;
    /** 通道号列表 */
    private List<Integer> channelNumbers;
    /** 光缆长度列表 (每通道) */
    private List<Integer> cableLengths;
    /** 光栅数量列表 (每通道) */
    private List<Integer> gratingCounts;
    /** 阈值列表 (每通道) */
    private List<Float> thresholds;

    // ==================== 202/204 数据消息专用 ====================
    /** 数据包总条数（用于拼包） */
    private int dataTotalLength;
    /** 当前数据包索引（从 1 开始） */
    private int dataPacketCount;
    /** 通道号 */
    private int channel;
    /** 数据类型：0=波长, 1=强度, 2=筛选后 */
    private int dataType;
    /** 数据点数量 */
    private int dataPointCount;
    /** 光栅点序号列表 */
    private List<Integer> dataPointNumbers;
    /** 数据点位置列表 (m) */
    private List<Float> dataPointPositions;
    /** 数据值列表 (波长nm 或 强度) */
    private List<Float> dataValues;

    // ==================== 204 专用坐标字段 ====================
    /** 坐标X列表 */
    private List<Float> coordinatesX;
    /** 坐标Y1列表 */
    private List<Float> coordinatesY1;
    /** 坐标Y2列表 */
    private List<Float> coordinatesY2;

    // ==================== Getters / Setters ====================

    public int getDirection() { return direction; }
    public void setDirection(int direction) { this.direction = direction; }

    public int getMessageType() { return messageType; }
    public void setMessageType(int messageType) { this.messageType = messageType; }

    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) { this.messageId = messageId; }

    public int getDeviceType() { return deviceType; }
    public void setDeviceType(int deviceType) { this.deviceType = deviceType; }

    public int getDeviceId() { return deviceId; }
    public void setDeviceId(int deviceId) { this.deviceId = deviceId; }

    public String getTimestamp() { return timestamp; }
    public void setTimestamp(String timestamp) { this.timestamp = timestamp; }

    public int getChannelCount() { return channelCount; }
    public void setChannelCount(int channelCount) { this.channelCount = channelCount; }

    public String getDeviceAddress() { return deviceAddress; }
    public void setDeviceAddress(String deviceAddress) { this.deviceAddress = deviceAddress; }

    public int getDeviceStatus() { return deviceStatus; }
    public void setDeviceStatus(int deviceStatus) { this.deviceStatus = deviceStatus; }

    public int getFaultType() { return faultType; }
    public void setFaultType(int faultType) { this.faultType = faultType; }

    public List<Integer> getChannelNumbers() { return channelNumbers; }
    public void setChannelNumbers(List<Integer> channelNumbers) { this.channelNumbers = channelNumbers; }

    public List<Integer> getCableLengths() { return cableLengths; }
    public void setCableLengths(List<Integer> cableLengths) { this.cableLengths = cableLengths; }

    public List<Integer> getGratingCounts() { return gratingCounts; }
    public void setGratingCounts(List<Integer> gratingCounts) { this.gratingCounts = gratingCounts; }

    public List<Float> getThresholds() { return thresholds; }
    public void setThresholds(List<Float> thresholds) { this.thresholds = thresholds; }

    public int getDataTotalLength() { return dataTotalLength; }
    public void setDataTotalLength(int dataTotalLength) { this.dataTotalLength = dataTotalLength; }

    public int getDataPacketCount() { return dataPacketCount; }
    public void setDataPacketCount(int dataPacketCount) { this.dataPacketCount = dataPacketCount; }

    public int getChannel() { return channel; }
    public void setChannel(int channel) { this.channel = channel; }

    public int getDataType() { return dataType; }
    public void setDataType(int dataType) { this.dataType = dataType; }

    public int getDataPointCount() { return dataPointCount; }
    public void setDataPointCount(int dataPointCount) { this.dataPointCount = dataPointCount; }

    public List<Integer> getDataPointNumbers() { return dataPointNumbers; }
    public void setDataPointNumbers(List<Integer> dataPointNumbers) { this.dataPointNumbers = dataPointNumbers; }

    public List<Float> getDataPointPositions() { return dataPointPositions; }
    public void setDataPointPositions(List<Float> dataPointPositions) { this.dataPointPositions = dataPointPositions; }

    public List<Float> getDataValues() { return dataValues; }
    public void setDataValues(List<Float> dataValues) { this.dataValues = dataValues; }

    public List<Float> getCoordinatesX() { return coordinatesX; }
    public void setCoordinatesX(List<Float> coordinatesX) { this.coordinatesX = coordinatesX; }

    public List<Float> getCoordinatesY1() { return coordinatesY1; }
    public void setCoordinatesY1(List<Float> coordinatesY1) { this.coordinatesY1 = coordinatesY1; }

    public List<Float> getCoordinatesY2() { return coordinatesY2; }
    public void setCoordinatesY2(List<Float> coordinatesY2) { this.coordinatesY2 = coordinatesY2; }

    /** 是否为数据消息 (202 或 204) */
    public boolean isDataMessage() {
        return messageType == 202 || messageType == 204;
    }

    /** 是否为状态消息 (201) */
    public boolean isStatusMessage() {
        return messageType == 201;
    }
}
