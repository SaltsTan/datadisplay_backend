package org.jeecg.modules.basic.dss.codec;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import org.jeecg.modules.basic.dss.DssMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * DSS 二进制帧解码器（小端字节序）
 *
 * 帧结构：
 * ┌──────────┬──────┬──────┬──────────┬──────┬──────────┬──────┬────┐
 * │ 帧头 8B  │方向1B│类型2B│消息ID 16B│设备2B│ 变长载荷 │时戳17B│@ 1B│
 * └──────────┴──────┴──────┴──────────┴──────┴──────────┴──────┴────┘
 *
 * Int16 / float 均为小端字节序
 */
public class DssFrameDecoder extends ByteToMessageDecoder {

    private static final Logger log = LoggerFactory.getLogger(DssFrameDecoder.class);

    private static final byte[] HEADER = "DataInfo".getBytes(StandardCharsets.US_ASCII);
    private static final byte HEADER_FIRST = 'D';
    private static final byte FRAME_TAIL = '@';
    /** 已同步标志：首次同步成功后不再打印跳字节日志 */
    private boolean synced;

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        // 1. 搜索帧头 "DataInfo"
        int frameStart = findFrameHeader(in);
        if (frameStart < 0) {
            // 未找到完整帧头，保留末尾 7 字节（可能包含部分帧头），其余丢弃
            if (in.readableBytes() > 7) {
                in.skipBytes(in.readableBytes() - 7);
            }
            return;
        }
        if (frameStart > in.readerIndex()) {
            int skipped = frameStart - in.readerIndex();
            if (!synced) {
                log.info("DSS 帧同步完成，已跳过 {} 字节", skipped);
                synced = true;
            }
            in.skipBytes(skipped);
        }

        // 2. 标记帧起始位置，解析失败可回退
        in.markReaderIndex();

        // 3. 读取帧头 (8 bytes)
        in.skipBytes(8);

        // 4. 流向码 (1 byte)
        if (in.readableBytes() < 1) { in.resetReaderIndex(); return; }
        int direction = in.readUnsignedByte();

        // 5. 消息类型 Int16 LE (2 bytes)
        if (in.readableBytes() < 2) { in.resetReaderIndex(); return; }
        int messageType = in.readShortLE();

        // 6. 消息ID (16 bytes ASCII)
        if (in.readableBytes() < 16) { in.resetReaderIndex(); return; }
        byte[] msgIdBytes = new byte[16];
        in.readBytes(msgIdBytes);
        String messageId = new String(msgIdBytes, StandardCharsets.US_ASCII).trim();

        // 7. 设备类型 Int16 LE (2 bytes)
        if (in.readableBytes() < 2) { in.resetReaderIndex(); return; }
        int deviceType = in.readShortLE();

        DssMessage msg = new DssMessage();
        msg.setDirection(direction);
        msg.setMessageType(messageType);
        msg.setMessageId(messageId);
        msg.setDeviceType(deviceType);

        // 8. 按消息类型解析变长载荷
        boolean parsed;
        switch (messageType) {
            case 201: parsed = parseStatusMessage(in, msg); break;
            case 202: parsed = parseDataMessage(in, msg);   break;
            case 203: parsed = parseControlMessage(in, msg); break;
            case 204: parsed = parseDataWithCoordsMessage(in, msg); break;
            default:
                log.warn("未知 DSS 消息类型: {}", messageType);
                skipToTail(in);
                return;
        }
        if (!parsed) { in.resetReaderIndex(); return; }

        // 9. 时间戳 (17 bytes ASCII, YYYYMMDDhhmmssSSS)
        if (in.readableBytes() < 17) { in.resetReaderIndex(); return; }
        byte[] tsBytes = new byte[17];
        in.readBytes(tsBytes);
        msg.setTimestamp(new String(tsBytes, StandardCharsets.US_ASCII));

        // 10. 帧尾 '@' (1 byte)
        if (in.readableBytes() < 1) { in.resetReaderIndex(); return; }
        byte tail = in.readByte();
        if (tail != FRAME_TAIL) {
            log.warn("DSS 帧尾不匹配 [期望@ 实际0x{}]，消息类型={}", Integer.toHexString(tail & 0xFF), messageType);
        }

        out.add(msg);
    }

    /**
     * 在缓冲区中搜索 "DataInfo" 帧头，返回其起始索引，未找到返回 -1
     */
    private int findFrameHeader(ByteBuf in) {
        int maxStart = in.writerIndex() - 8;
        for (int i = in.readerIndex(); i <= maxStart; i++) {
            if (in.getByte(i) != HEADER_FIRST) continue;
            boolean match = true;
            for (int j = 1; j < 8; j++) {
                if (in.getByte(i + j) != HEADER[j]) { match = false; break; }
            }
            if (match) return i;
        }
        return -1;
    }

    // ==================== 各消息类型载荷解析 ====================

    private boolean parseStatusMessage(ByteBuf in, DssMessage msg) {
        int start = in.readerIndex();
        if (in.readableBytes() < 4) return false;

        msg.setDeviceId(in.readShortLE());
        int channelCount = in.readUnsignedByte();
        msg.setChannelCount(channelCount);

        if (in.readableBytes() < 8) { in.readerIndex(start); return false; }
        byte[] addr = new byte[8];
        in.readBytes(addr);
        msg.setDeviceAddress(new String(addr, StandardCharsets.US_ASCII).trim());

        if (in.readableBytes() < 2) { in.readerIndex(start); return false; }
        msg.setDeviceStatus(in.readUnsignedByte());
        msg.setFaultType(in.readUnsignedByte());

        if (in.readableBytes() < channelCount) { in.readerIndex(start); return false; }
        List<Integer> chNums = new ArrayList<>();
        for (int i = 0; i < channelCount; i++) chNums.add((int) in.readUnsignedByte());
        msg.setChannelNumbers(chNums);

        if (in.readableBytes() < 2 * channelCount) { in.readerIndex(start); return false; }
        List<Integer> lengths = new ArrayList<>();
        for (int i = 0; i < channelCount; i++) lengths.add((int) in.readShortLE());
        msg.setCableLengths(lengths);

        if (in.readableBytes() < 2 * channelCount) { in.readerIndex(start); return false; }
        List<Integer> gratings = new ArrayList<>();
        for (int i = 0; i < channelCount; i++) gratings.add((int) in.readShortLE());
        msg.setGratingCounts(gratings);

        if (in.readableBytes() < 4 * channelCount) { in.readerIndex(start); return false; }
        List<Float> thresh = new ArrayList<>();
        for (int i = 0; i < channelCount; i++) thresh.add(in.readFloatLE());
        msg.setThresholds(thresh);

        return true;
    }

    private boolean parseDataMessage(ByteBuf in, DssMessage msg) {
        int start = in.readerIndex();
        if (in.readableBytes() < 10) return false;

        msg.setDeviceId(in.readShortLE());
        msg.setDataTotalLength(in.readShortLE());   // 数据包总条数
        msg.setDataPacketCount(in.readShortLE());   // 数据包索引
        msg.setChannel(in.readUnsignedByte());
        msg.setDataType(in.readUnsignedByte());
        int pointCount = in.readShortLE();
        msg.setDataPointCount(pointCount);

        if (pointCount <= 0) return true;

        int needed = 2 * pointCount;
        if (in.readableBytes() < needed) { in.readerIndex(start); return false; }
        List<Integer> numbers = new ArrayList<>();
        for (int i = 0; i < pointCount; i++) numbers.add((int) in.readShortLE());
        msg.setDataPointNumbers(numbers);

        needed = 4 * pointCount;
        if (in.readableBytes() < needed) { in.readerIndex(start); return false; }
        List<Float> positions = new ArrayList<>();
        for (int i = 0; i < pointCount; i++) positions.add(in.readFloatLE());
        msg.setDataPointPositions(positions);

        if (in.readableBytes() < needed) { in.readerIndex(start); return false; }
        List<Float> values = new ArrayList<>();
        for (int i = 0; i < pointCount; i++) values.add(in.readFloatLE());
        msg.setDataValues(values);

        return true;
    }

    private boolean parseControlMessage(ByteBuf in, DssMessage msg) {
        int start = in.readerIndex();
        if (in.readableBytes() < 8) return false;

        msg.setDeviceId(in.readShortLE());
        msg.setChannel(in.readUnsignedByte());
        msg.setDataType(in.readUnsignedByte());
        msg.setThresholds(new ArrayList<>());
        msg.getThresholds().add(in.readFloatLE());

        return true;
    }

    private boolean parseDataWithCoordsMessage(ByteBuf in, DssMessage msg) {
        int start = in.readerIndex();
        if (in.readableBytes() < 10) return false;

        msg.setDeviceId(in.readShortLE());
        msg.setDataTotalLength(in.readShortLE());
        msg.setDataPacketCount(in.readShortLE());
        msg.setChannel(in.readUnsignedByte());
        msg.setDataType(in.readUnsignedByte());

        int coordCount = in.readShortLE();
        if (coordCount <= 0) return true;

        int needed = 4 * coordCount;
        if (in.readableBytes() < needed) { in.readerIndex(start); return false; }
        List<Float> xs = new ArrayList<>();
        for (int i = 0; i < coordCount; i++) xs.add(in.readFloatLE());
        msg.setCoordinatesX(xs);

        if (in.readableBytes() < needed) { in.readerIndex(start); return false; }
        List<Float> y1s = new ArrayList<>();
        for (int i = 0; i < coordCount; i++) y1s.add(in.readFloatLE());
        msg.setCoordinatesY1(y1s);

        if (in.readableBytes() < needed) { in.readerIndex(start); return false; }
        List<Float> y2s = new ArrayList<>();
        for (int i = 0; i < coordCount; i++) y2s.add(in.readFloatLE());
        msg.setCoordinatesY2(y2s);

        return true;
    }

    // ==================== 工具方法 ====================

    private void skipToTail(ByteBuf in) {
        int idx = in.bytesBefore(FRAME_TAIL);
        if (idx >= 0) in.skipBytes(idx + 1);
    }
}
