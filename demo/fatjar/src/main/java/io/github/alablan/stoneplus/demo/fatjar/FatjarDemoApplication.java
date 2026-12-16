package io.github.alablan.stoneplus.demo.fatjar;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.event.EventListener;

/**
 * 发版 / 回滚 / 服务集重启验证用的最小服务（fatjar 形态，java -jar 启动）。
 * 随机端口监听，GET /ok 返回 ok。
 */
@SpringBootApplication
public class FatjarDemoApplication {

    private static final Logger log = LoggerFactory.getLogger(FatjarDemoApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(FatjarDemoApplication.class, args);
    }

    /** 实际端口确定后打一条固定格式日志，供发版/重启验证工具 grep。 */
    @EventListener
    public void onWebServerInitialized(WebServerInitializedEvent event) {
        log.info("DEMO-READY service=demo-fatjar port={} health=/ok", event.getWebServer().getPort());
    }
}
