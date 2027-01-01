package com.example.meeting;

/** 全部使用无需注册的公共服务；想换成自己的服务器改这里即可。 */
final class Config {
    /** 只用来交换打洞信息，内容端到端加密。所有成员必须一致。 */
    static final String MQTT_BROKER = "ssl://broker.emqx.io:8883";

    static final String[] STUN_SERVERS = {
            "stun:stun.miwifi.com:3478",
            "stun:stun.chat.bilibili.com:3478",
            "stun:stun.cloudflare.com:3478",
    };

    /** 可选的中继服务器（如自建 coturn），打洞失败时使用。留空则不用。 */
    static final String TURN_URL = "";
    static final String TURN_USER = "";
    static final String TURN_PASSWORD = "";

    private Config() {}
}
