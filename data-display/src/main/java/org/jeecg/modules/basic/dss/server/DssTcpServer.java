package org.jeecg.modules.basic.dss.server;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import org.jeecg.modules.basic.dss.codec.DssFrameDecoder;
import org.jeecg.modules.basic.dss.handler.DssServerHandler;
import org.jeecg.modules.basic.dss.service.DssDataSaveService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.annotation.Resource;

/**
 * DSS TCP 服务端
 *
 * 使用 Netty NIO 监听指定端口，接收 DSS 本地服务器推送的二进制帧数据。
 * 启动/关闭由 Spring 容器生命周期管理。
 */
@Component
public class DssTcpServer {

    private static final Logger log = LoggerFactory.getLogger(DssTcpServer.class);

    @Value("${dss.server.port:9000}")
    private int port;

    @Value("${dss.server.enabled:true}")
    private boolean enabled;

    @Resource
    private DssDataSaveService dataSaveService;

    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;
    private Channel serverChannel;

    @PostConstruct
    public void start() {
        if (!enabled) {
            log.info("DSS TCP Server 已禁用（dss.server.enabled=false）");
            return;
        }

        bossGroup = new NioEventLoopGroup(1);
        workerGroup = new NioEventLoopGroup();

        try {
            ServerBootstrap bootstrap = new ServerBootstrap();
            bootstrap.group(bossGroup, workerGroup)
                    .channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 128)
                    .childOption(ChannelOption.SO_KEEPALIVE, true)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline()
                                    .addLast(new DssFrameDecoder())
                                    .addLast(new DssServerHandler(dataSaveService));
                        }
                    });

            serverChannel = bootstrap.bind(port).sync().channel();
            log.info("DSS TCP Server 已启动，监听端口: {}", port);
        } catch (Exception e) {
            log.error("DSS TCP Server 启动失败", e);
            stopQuietly();
        }
    }

    @PreDestroy
    public void stop() {
        log.info("DSS TCP Server 正在关闭...");
        if (serverChannel != null) {
            serverChannel.close();
        }
        stopQuietly();
        log.info("DSS TCP Server 已关闭");
    }

    private void stopQuietly() {
        if (bossGroup != null) {
            try { bossGroup.shutdownGracefully().sync(); } catch (InterruptedException ignored) {}
        }
        if (workerGroup != null) {
            try { workerGroup.shutdownGracefully().sync(); } catch (InterruptedException ignored) {}
        }
    }
}
