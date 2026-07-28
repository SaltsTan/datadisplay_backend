package org.jeecg.modules.basic.dss.handler;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import org.jeecg.modules.basic.dss.DssMessage;
import org.jeecg.modules.basic.dss.service.DssDataSaveService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * DSS 服务端消息分发处理器
 *
 * 将解码后的消息按类型路由到对应的处理逻辑：
 * - 201 (状态) → 记录设备注册信息
 * - 202 (数据) → 保存到 wavedata 表
 * - 204 (含坐标数据) → 保存到 wavedata 表
 */
public class DssServerHandler extends SimpleChannelInboundHandler<DssMessage> {

    private static final Logger log = LoggerFactory.getLogger(DssServerHandler.class);

    private final DssDataSaveService dataSaveService;

    public DssServerHandler(DssDataSaveService dataSaveService) {
        this.dataSaveService = dataSaveService;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, DssMessage msg) {
        log.info("收到 DSS 消息: 类型={}, 设备ID={}, 通道={}, 数据点数={}",
                msg.getMessageType(), msg.getDeviceId(),
                msg.getChannel(), msg.getDataPointCount());

        switch (msg.getMessageType()) {
            case 201:
                handleStatusMessage(msg);
                break;
            case 202:
                handleDataMessage(msg);
                break;
            case 204:
                handleDataWithCoordsMessage(msg);
                break;
            case 203:
                log.info("收到 203 控制消息（平台下发阈值），暂不处理。设备={}, 通道={}",
                        msg.getDeviceId(), msg.getChannel());
                break;
            default:
                log.warn("未处理的消息类型: {}", msg.getMessageType());
        }
    }

    private void handleStatusMessage(DssMessage msg) {
        log.info("DSS 设备注册: 设备ID={}, 通道数={}, 通道列表={}, 状态={}",
                msg.getDeviceId(), msg.getChannelCount(),
                msg.getChannelNumbers(), msg.getDeviceStatus() == 1 ? "在线" : "离线");
    }

    private void handleDataMessage(DssMessage msg) {
        try {
            dataSaveService.saveDataMessage(msg);
        } catch (Exception e) {
            log.error("保存 DSS 数据消息失败: 设备={}, 通道={}", msg.getDeviceId(), msg.getChannel(), e);
        }
    }

    private void handleDataWithCoordsMessage(DssMessage msg) {
        try {
            dataSaveService.saveDataMessage(msg);
            if (msg.getCoordinatesX() != null && !msg.getCoordinatesX().isEmpty()) {
                log.debug("DSS 204 含位置坐标: 设备={}, 通道={}, 坐标数={}",
                        msg.getDeviceId(), msg.getChannel(), msg.getCoordinatesX().size());
            }
        } catch (Exception e) {
            log.error("保存 DSS 204 数据消息失败: 设备={}, 通道={}", msg.getDeviceId(), msg.getChannel(), e);
        }
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) {
        log.info("DSS 设备 TCP 连接建立: {}", ctx.channel().remoteAddress());
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        log.info("DSS 设备 TCP 连接断开: {}", ctx.channel().remoteAddress());
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.error("DSS 连接异常: {}", ctx.channel().remoteAddress(), cause);
        ctx.close();
    }
}
