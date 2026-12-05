package com.nexa.chat.backend.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("nexa.messaging.direct-wss")
record DirectWssProperties(
    @DefaultValue("32") int maxConnections,
    @DefaultValue("16384") int maxFrameBytes,
    @DefaultValue("16") int maxQueue,
    @DefaultValue("8") int maxSubscriptions,
    @DefaultValue("8") int messagesPerSecond,
    @DefaultValue("15") int heartbeatSeconds,
    @DefaultValue("60") int idleSeconds,
    @DefaultValue("5000") int sendTimeoutMs) {

  DirectWssProperties {
    check(maxConnections, 1024);
    check(maxFrameBytes, 65536);
    check(maxQueue, 128);
    check(maxSubscriptions, 64);
    check(messagesPerSecond, 100);
    check(heartbeatSeconds, 300);
    check(idleSeconds, 1800);
    check(sendTimeoutMs, 30000);
  }

  private static void check(int value, int ceiling) {
    if (value < 1 || value > ceiling) throw new IllegalArgumentException("Invalid DIRECT WSS resource limit");
  }
}
