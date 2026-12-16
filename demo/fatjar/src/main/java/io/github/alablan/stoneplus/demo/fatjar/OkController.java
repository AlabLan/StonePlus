package io.github.alablan.stoneplus.demo.fatjar;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 健康探针：GET /ok -> "ok"（纯文本，方便 curl 直接断言）。 */
@RestController
public class OkController {

    @GetMapping("/ok")
    public String ok() {
        return "ok";
    }
}
