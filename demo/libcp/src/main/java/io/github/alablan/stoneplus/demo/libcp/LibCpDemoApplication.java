package io.github.alablan.stoneplus.demo.libcp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.event.EventListener;

/**
 * 发版 / 回滚 / 服务集重启验证用的最小服务（lib 分离形态，java -cp 启动）。
 * 随机端口监听，GET /ok 返回 ok。
 */
@SpringBootApplication
public class LibCpDemoApplication {

    private static final Logger log = LoggerFactory.getLogger(LibCpDemoApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(LibCpDemoApplication.class, args);
    }

    /** 实际端口确定后打一条固定格式日志，供发版/重启验证工具 grep。 */
    @EventListener
    public void onWebServerInitialized(WebServerInitializedEvent event) {
        log.info("DEMO-READY service=demo-libcp port={} health=/ok", event.getWebServer().getPort());
    }
}
